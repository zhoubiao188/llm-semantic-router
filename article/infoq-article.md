> 完整可运行代码：https://github.com/zhoubiao188/llm-semantic-router
>
> Java 17，零运行时依赖，44 个测试。本文所有数字都可以用一条 Maven 命令复现。

## 一、Agent 上线之后，钱到底花在哪了

很多团队做 AI Agent，第一版跑通之后都会遇到同一个问题：效果还行，但账单不敢看。

把调用日志拉出来，浪费通常集中在三个地方。

第一类是**重复请求**。客服 FAQ、工单分类、意图识别这类场景，用户问法高度重复：“如何申请退款”“退款怎么申请”“请问退款怎么操作”，在向量空间里几乎是同一个问题，但每次都完整走了一遍大模型。一个日活几千的系统，一天重复调用几万次并不夸张。

第二类是**过度使用大模型**。很多实现图省事，所有请求都打给旗舰模型：一句“帮我判断这段文本是投诉还是咨询”也走最贵的档位。实际上这类任务用小模型就够了，真正需要强推理的请求可能不到 20%。

第三类是**无效重试**。便宜模型偶尔输出格式不对，代码直接抛异常重试，既不校验也不升级；或者反过来，一失败就无脑换最贵的模型，成本瞬间失控。

这三个问题对应三种工程手段：**语义缓存、分级路由、校验驱动的升级**。本文用一个可运行的 Java 项目把它们串起来，并用 600 次调用的合成负载做对照实验。

先把结论放在前面：在本文的负载下，相对“全部请求走 PRO”的基线，成本下降 92.7%，P50 延迟从 727ms 降到 122ms，P95 延迟下降 41.8%，JSON 有效回答率保持 100%。

注意，这是**合成负载 + 模拟延迟**的结果，不是某家厂商的真实基准。具体口径在第六节会讲清楚。

## 二、先定边界：什么能缓存，什么不能

在写代码之前，先把“缓存”这件事的边界想清楚，比选向量库重要得多。

适合缓存的：

- 高频、答案稳定的 FAQ，比如退款流程、发票申请、物流查询
- 同一租户内、语义等价的问题
- 对时效不敏感的知识型回答

不适合缓存的：

- 带用户隐私或账户状态的回答，比如“我的订单到哪了”
- 价格、库存、政策这类随时变化的数据
- 需要强推理、答案发散的请求
- 涉及资金、合规、医疗等高风险决策

这个项目把缓存范围收敛到“FAQ 类结构化回答”，并且用四个维度做隔离：租户、prompt 版本、任务类型、是否要求 JSON。少一个维度，都可能把错误答案喂给用户。

## 三、整体架构

整个请求链路是这样的：

```text
                       +------------------------------+
                       |          ReliableLlm         |
  request ------------>|                              |
                       |  1. 语义缓存（精确 + 向量）  |--命中--> 返回（成本 0）
                       |  2. 路由：任务 / 预算 / 档位 |
                       |  3. 调用模型                 |
                       |  4. JSON / 业务校验          |--失败--> 升级下一档
                       |  5. 校验通过后回填缓存       |
                       +--------------+---------------+
                                      |
                   +------------------+------------------+
                   v                  v                  v
              LlmClient          SemanticCache       MetricsCollector
         Fake / OpenAI 兼容    exact + cosine + TTL   token / 成本 / P95
```

四个组件各管一件事：

- `SemanticCache`：精确匹配 + 语义匹配，带 TTL、LRU、租户隔离
- `ModelRouter`：按任务类型选初始档位，尊重调用方的 `maxTier`
- `ResponseValidator`：判断输出是否可用，决定要不要升级
- `BudgetGuard`：单次成本上限 + 整批预算上限

核心原则只有一句话：**缓存先于路由，校验先于缓存，升级先于重试。**

## 四、语义缓存：真正的难点不是向量检索

### 4.1 缓存 key 必须带指纹

很多语义缓存的实现只存“问题 → 答案”，上线后很快会遇到三类事故：prompt 改了但缓存没失效、A 租户看到了 B 租户的答案、分类任务复用了问答任务的缓存。

所以 key 至少要有四个部分：

```java
String taskKey = request.taskType().name()
        + (request.requireJson() ? ":json" : ":text");

Optional<SemanticCache.Hit> hit = cache.get(
        request.tenantId(),
        request.promptVersion(),
        taskKey,
        request.question(),
        minCachedTier);
```

- `tenantId`：缓存按租户隔离，避免数据越权
- `promptVersion`：prompt 一改，版本号必须变，旧缓存自然失效
- `taskType + requireJson`：同一个问题做 FAQ 回答和意图分类，答案完全不同
- `minCachedTier`：缓存里是 LITE 的回答，REASONING 请求不会直接复用

### 4.2 两级命中：先精确，再语义

第一级是精确匹配：把问题做归一化（去标点、去“请问/谢谢”等社交词、统一同义词），拼上指纹后查哈希表。这一级成本最低，能吃掉大量完全重复的请求。

第二级才是向量检索：在同一租户、同一 prompt 版本、同一任务类型下，计算余弦相似度，超过阈值才命中。

```java
// 精确匹配：归一化后的字符串完全相同
Entry exact = exactIndex.get(exactKey);
if (exact != null && exact.response.tier().atLeast(minTier)) {
    return Optional.of(new Hit(exact.response.asCached(), 1.0, true));
}

// 语义匹配：同租户内取相似度最高的条目
double similarity = Vectors.cosine(queryVector, entry.vector);
if (similarity >= similarityThreshold) {
    return Optional.of(new Hit(entry.response.asCached(), similarity, false));
}
```

演示项目用 `HashingEmbedder`：领域词典最长匹配分词 + 词频哈希 + L2 归一化，零依赖、可离线跑。生产环境换成 `text-embedding-3-small`、`bge-m3` 或自建向量模型即可，`Embedder` 接口不用改。

### 4.3 TTL、LRU 与档位约束

缓存不是建完就不管了。这个实现里有三个治理点：

- **TTL**：默认 24 小时，按条目惰性过期。政策、价格类问题应该用更短的 TTL。
- **LRU**：按租户限制条目数，超出后淘汰最久未访问的条目，避免 JVM 堆无限增长。
- **档位约束**：缓存条目的模型档位必须不低于请求要求的最低档位，防止“强推理请求拿到便宜模型的答案”。

### 4.4 阈值：0.85 不是拍脑袋

这是整个项目里最容易被低估的地方。

很多人会凭感觉设一个 0.75 或 0.8，觉得“差不多就行”。但语义缓存最危险的失败不是“没命中”，而是**命中了错误答案**。没命中最多多花一次模型调用；命中了错误答案，用户看到的就是错的，而且 JSON 校验、格式校验都发现不了。

项目里准备了两组标注：

- **同义问题对**：同一意图下的不同问法，应该命中
- **困难负样本**：同一个模板、不同意图，字面很像但答案不同，不应该命中

例如：

- “如何申请退款” vs “如何申请退货”：相似度 0.667，不应该命中
- “退款责任划分是什么” vs “退货责任划分是什么”：相似度 0.833，0.80 阈值会误命中

在 80 个同义问题对和 360 个困难负样本上扫阈值，结果如下：

| 阈值 | 同义问题召回率 | 问答跨意图误命中率 | 长尾同模板误命中率 |
|---:|---:|---:|---:|
| 0.60 | 100.0% | 12.5% | 100.0% |
| 0.65 | 100.0% | 12.5% | 100.0% |
| 0.70 | 98.8% | 0.0% | 100.0% |
| 0.75 | 98.8% | 0.0% | 2.2% |
| 0.80 | 98.8% | 0.0% | 2.2% |
| 0.85 | 91.3% | 0.0% | 0.0% |
| 0.90 | 91.3% | 0.0% | 0.0% |
| 0.95 | 91.3% | 0.0% | 0.0% |

0.75 和 0.80 的召回率更高，但仍有 2.2% 的困难负样本会被误命中。0.85 把误命中降到 0，代价是召回从 98.8% 降到 91.3%。

这个项目默认取 **0.85**：宁可少命中，不可错命中。真实业务不要照抄这个数，拿自己的流量采样一批“同义 / 不同义”对，扫一遍再定。

还有一个容易被忽略的点：**即使阈值是 0.85，也要记录每次命中的相似度和原始问题**。线上出现“答案不对”的投诉时，这是唯一能快速定位是不是缓存污染的证据。

## 五、路由：把贵模型留给真正需要它的请求

### 5.1 按任务类型选初始档位

路由规则不复杂，关键是承认“不是所有任务都需要旗舰模型”：

| 任务类型 | 默认档位 | 理由 |
|---|---|---|
| FAQ | LITE | 答案相对固定，格式可校验 |
| CLASSIFY | LITE | 分类边界清晰，小模型足够 |
| EXTRACT | STANDARD | 需要更稳定的结构化输出 |
| WRITING | STANDARD | 语言质量要求更高 |
| REASONING | PRO | 复杂推理，便宜模型容易错 |

```java
ModelTier base = switch (request.taskType()) {
    case FAQ, CLASSIFY -> ModelTier.LITE;
    case EXTRACT, WRITING -> ModelTier.STANDARD;
    case REASONING -> ModelTier.PRO;
};
return base.ordinal() <= request.maxTier().ordinal()
        ? base : request.maxTier();
```

`maxTier` 是硬上限：业务方可以明确说“这个接口最多用 STANDARD”，路由不会越权。

### 5.2 升级由校验触发，而不是凭感觉

真正的难点不是“选一个档位”，而是“怎么知道便宜模型这次没答好”。

这个项目用 `ResponseValidator` 做闸门。演示版校验 JSON 结构：必须是对象、必须有 `intent` 和 `answer` 字段、`answer` 不能太短、`intent` 必须在允许集合里；模型把 JSON 包在 Markdown 代码块里也能兼容。

只有校验通过的回答才会写入缓存。失败的回答不会污染缓存，也不会直接返回给用户。

```java
LlmResponse response = client.complete(request, tier);
double cost = prices.costUsd(tier, response.inputTokens(), response.outputTokens());
budget.record(cost);
metrics.llmCalled(response);
metrics.cost(cost);

var result = validator.validate(request, response);
if (result.valid()) {
    cache.put(request.tenantId(), request.promptVersion(),
            taskKey, request.question(), response);
    return response.withLatency(totalLatencyMs);
}

metrics.invalidOutput();
// 当前档位失败，进入下一档
```

网络错误和质量问题要分开处理：

- 网络错误：同一档位重试一次，避免偶发超时直接升级
- 质量不合格：不在同一档位反复重试，直接升级到下一档

这是个很实用的细节。格式不对通常不是“再试一次就好”，而是模型能力不够；同一档位重试只会多花钱。

### 5.3 预算护栏

Agent 和普通 API 最大的区别是：它可能循环。一个 planning 循环跑 20 步，每步都调用模型，很容易把预算跑穿。

项目里有两层护栏：

- `maxCostUsd`：单次请求的成本上限，调用前用 token 估算拦截
- `BudgetGuard`：整批预算上限，每次调用后记账，超了直接停

```java
if (!budget.canAfford(estimatedCost, request.maxCostUsd())) {
    throw new LlmException("budget exceeded: " + estimatedCost);
}
```

演示里把整批预算设为 10 美元、单次上限 1 美分，600 次请求远低于上限；生产里应该按租户、按天、按业务线分别设预算。

## 六、600 次调用的对照实验

### 6.1 负载设计

负载是合成的，但结构贴近客服 Agent 的真实分布：

- **240 次高频 FAQ**：40 个问题 × 3 种表面写法 × 每个写法重复 2 次
- **360 次长尾一次性问题**：8 个意图 × 45 个方面，每个只出现一次
- 单租户、`promptVersion=faq-v3`、要求 JSON 输出

价格表按“档位之间的典型倍率”设定（USD / 1M tokens）：

| 档位 | 输入 | 输出 |
|---|---:|---:|
| LITE | 0.15 | 0.60 |
| STANDARD | 0.75 | 3.00 |
| PRO | 2.50 | 10.00 |

延迟是 `FakeLlmClient` 按档位设定的模拟值：LITE 110-160ms，STANDARD 280-370ms，PRO 650-810ms；缓存命中按 2ms 计。不是线上实测，但同一套模型下相对关系是稳定的。

### 6.2 五组对照

| 方案 | LLM 调用 | 缓存命中率 | PRO 调用 | 总成本 USD | 单次成本 USD | P50 ms | P95 ms | 有效回答率 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 全部 PRO（无缓存） | 600 | 0.0% | 600 | 0.495167 | 0.000825 | 727 | 801 | 99.17% |
| 默认 STANDARD + 升级（无缓存） | 646 | 0.0% | 46 | 0.182622 | 0.000304 | 329 | 1025 | 100.00% |
| PRO + 语义缓存 | 370 | 38.3% | 370 | 0.306992 | 0.000512 | 681 | 798 | 99.83% |
| 分级路由（无缓存） | 713 | 0.0% | 11 | 0.061156 | 0.000102 | 141 | 486 | 100.00% |
| **分级路由 + 语义缓存** | **435** | **38.3%** | **5** | **0.035908** | **0.000060** | **122** | **466** | **100.00%** |

几个数字值得展开说。

**第一，路由是降本的主力。** 600 次请求，全部走 PRO 是 0.495 美元；分级路由后调用次数反而变成 713 次（600 次 LITE + 102 次 STANDARD + 11 次 PRO），但成本只有 0.061 美元，降到约 1/8。原因很简单：大部分 FAQ 和分类请求落在了 LITE，只有 11 次真正用到 PRO。

调用次数变多不是因为路由“低效”，而是因为便宜模型输出不合格时会升级：600 次初始调用 + 113 次升级尝试。用一点额外调用换掉 16 倍的价格差，是划算的。

**第二，缓存是延迟和成本的双重杠杆。** 在路由基础上加缓存，调用次数从 713 降到 435，成本从 0.061 降到 0.036 美元；P50 从 141ms 降到 122ms，而基线的 P50 是 727ms。

缓存命中率 38.3%，其中精确命中 158 次、语义命中 72 次。注意，精确命中里有一部分是“表面写法不同、归一化后相同”的问题，比如“请问如何申请退款”和“如何申请退款，谢谢”。

**第三，P95 的改善远小于 P50。** 基线的 P95 是 801ms，优化后是 466ms，只下降 41.8%。因为 P95 被“升级到 STANDARD/PRO 的慢请求”占据，缓存救不了这部分。想继续压 P95，需要的是并行化、流式返回、超时降级，而不是继续加缓存。

**第四，有效回答率不等于答案正确率。** 表里的“有效回答率”只代表 JSON 结构校验通过。缓存可能返回一个格式完美但语义错误的答案——这正是 0.85 阈值存在的理由，也是生产环境要加 LLM Judge 或业务规则的原因。

### 6.3 关于基准的诚实说明

- 负载是合成的，重复率和长尾比例可以换成你自己的采样
- 延迟是模拟值，不是线上实测
- 成本按 token 估算和示例价目表计算，实际采购价不同，结论会变
- 没有测 embedding 服务的成本；真实系统里 embedding 也要算钱
- 没有测缓存存储（Redis / 向量库）的网络开销

把这些变量换掉，绝对数字会变；但“路由降本、缓存降延迟、校验保质量”这三个方向是稳定的。

## 七、怎么接进现有系统

项目是零运行时依赖的 Java 17 库，可以嵌进 Spring Boot，也可以单独做模型网关。

```bash
git clone https://github.com/zhoubiao188/llm-semantic-router.git
cd llm-semantic-router

mvn test                 # 44 个测试
mvn -q compile exec:java # 跑 5 组对照 + 阈值实验
```

接真实模型：

```bash
export OPENAI_API_KEY=sk-...
export OPENAI_BASE_URL=https://api.openai.com/v1
export OPENAI_MODEL_LITE=gpt-4o-mini
export OPENAI_MODEL_STANDARD=gpt-4o
export OPENAI_MODEL_PRO=gpt-4.1
```

```java
LlmClient client = OpenAiCompatibleClient.fromEnv();

ReliableLlm llm = new ReliableLlm(
        client,
        SemanticCache.defaults(),
        new ModelRouter(),
        new BudgetGuard(5.0),
        PriceBook.defaultBook(),
        new JsonOutputValidator(Set.of("退款", "发票", "物流", "账号")),
        new MetricsCollector());

LlmResponse response = llm.ask(LlmRequest.faq("tenant-a", "如何申请退款"));
```

换真实 embedding 只需要实现一个接口：

```java
public final class BgeEmbedder implements Embedder {
    public String normalize(String text) {
        return QueryNormalizer.normalize(text);
    }

    public float[] embed(String text) {
        // 调 embedding API 或本地模型
    }

    public int dimension() {
        return 1024;
    }
}
```

如果做成独立网关，Spring Boot 里可以用一个 `@RestController` 包住 `ReliableLlm.ask()`，把租户 ID、prompt 版本、任务类型放进请求头；也可以做成 SDK，让业务代码直接调用。

## 八、生产化清单

最后列一份落地清单，都是这个项目在设计时踩过或刻意规避的坑。

1. **向量索引不要放 JVM 堆**。演示版用内存 Map，生产换 Redis + pgvector、Milvus 或 Elasticsearch。
2. **embedding 模型版本写进缓存 key**。换模型等于换语义空间，旧缓存必须整体失效。
3. **用真实流量标阈值**。不要照抄 0.85，至少标 200 对同义问题和 200 对困难负样本。
4. **缓存命中要可审计**。记录命中来源、相似度、原始问题、命中的答案版本。
5. **高风险场景不要只靠 JSON 校验**。退款、合规、医疗类回答加业务规则或 LLM Judge。
6. **按内容类型设 TTL**。价格、政策类问题用小时级 TTL，流程类可以用天级。
7. **监控误命中投诉率**。命中率不是越高越好，错误答案的投诉才是最终指标。
8. **给每个租户设预算**。不然一个大客户就能把整天的额度跑完。
9. **升级要有上限**。最多升到 PRO，不能无限循环；每次升级都要记录原因。
10. **先灰度一个场景**。从 FAQ 或分类这种低风险、高重复的场景开始，验证阈值和成本，再推广到核心链路。

## 九、写在最后

AI Agent 的成本优化，不是“换个便宜模型”这么简单。它是一套组合拳：

- 用语义缓存吃掉重复请求
- 用分级路由把贵模型留给真正需要它的任务
- 用输出校验和升级机制兜住质量
- 用预算护栏防止 Agent 循环失控
- 用可观测指标让每一次优化都可验证

本文的完整代码、测试、基准和阈值实验都在 GitHub 上：

**https://github.com/zhoubiao188/llm-semantic-router**

44 个测试覆盖了缓存命中、租户隔离、TTL、LRU、升级、预算、真实 HTTP 客户端等关键路径。你可以直接 `mvn test`，也可以把 `WorkloadGenerator` 换成自己的业务采样，看看这套方案在你的流量上能省多少。

如果这篇文章对你有帮助，欢迎在仓库点个 Star，或者在评论区聊聊你们线上遇到的缓存误命中问题。
