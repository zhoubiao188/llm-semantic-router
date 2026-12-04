# llm-semantic-router

**给 LLM / AI Agent 加一层“语义缓存 + 分级路由 + 输出校验 + 成本护栏”的模型网关。**

零运行时依赖（Java 17），44 个测试，一条命令跑出可复现的对照基准。

InfoQ 实战文章：https://xie.infoq.cn/article/580d0aa288c7fc77cbc2d61c6

- 高频问题命中缓存，直接返回，成本 ≈ 0
- 低风险任务先走便宜模型，JSON 校验失败再逐级升级
- 按租户 / prompt 版本 / 任务类型隔离，避免串答案
- 单次成本上限 + 整批预算上限，防止 Agent 循环烧钱

## 实测结果（合成负载，600 次调用）

> 成本按 token 用量 × 价目表计算；延迟为按档位设定的模拟值；完整说明见下文“关于基准的诚实说明”。

| 方案 | LLM 调用 | 缓存命中率 | PRO 调用 | 总成本 USD | 单次成本 USD | P50 ms | P95 ms | 有效回答率 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 全部 PRO（无缓存） | 600 | 0.0% | 600 | 0.495167 | 0.000825 | 727 | 801 | 99.17% |
| 默认 STANDARD + 升级（无缓存） | 646 | 0.0% | 46 | 0.182622 | 0.000304 | 329 | 1025 | 100.00% |
| PRO + 语义缓存 | 370 | 38.3% | 370 | 0.306992 | 0.000512 | 681 | 798 | 99.83% |
| 分级路由（无缓存） | 713 | 0.0% | 11 | 0.061156 | 0.000102 | 141 | 486 | 100.00% |
| **分级路由 + 语义缓存** | **435** | **38.3%** | **5** | **0.035908** | **0.000060** | **122** | **466** | **100.00%** |

- 相对“全部 PRO”：成本下降 **92.7%**，P95 延迟下降 **41.8%**，P50 延迟从 727ms 降到 122ms
- 相对“默认 STANDARD + 升级”：成本下降 **80.3%**
- 缓存命中拆分：精确 158 次 + 语义 72 次，节省成本约 $0.011

### 阈值实验（同一 Embedder，标注集上扫描）

| 阈值 | 同义问题召回率 | 问答跨意图误命中率 | 长尾同模板误命中率 |
|---:|---:|---:|---:|
| 0.60 | 100.0% | 12.5% | 100.0% |
| 0.65 | 100.0% | 12.5% | 100.0% |
| 0.70 | 98.8% | 0.0% | 100.0% |
| 0.75 | 98.8% | 0.0% | 2.2% |
| 0.80 | 98.8% | 0.0% | 2.2% |
| **0.85** | **91.3%** | **0.0%** | **0.0%** |
| 0.90 | 91.3% | 0.0% | 0.0% |
| 0.95 | 91.3% | 0.0% | 0.0% |

0.75 / 0.80 看起来更划算，但会把“支付失败原因”命中到“会员失败原因”这类同模板、跨意图的问题上。
JSON 校验发现不了这种错误，用户会拿到错答案。默认取 **0.85**，宁可少命中，不可错命中。

## 快速开始

```bash
# 测试（44 个）
mvn test

# 跑 5 组对照 + 阈值实验
mvn -q compile exec:java
```

无需 API Key，默认使用确定性 `FakeLlmClient`，任何机器上结果一致。

## 架构

```
                       ┌──────────────────────────────┐
                       │          ReliableLlm         │
  request ────────────▶│                              │
                       │  1. 语义缓存（精确 + 向量）  │──命中──▶ 返回（成本 0）
                       │  2. 路由：任务 / 预算 / 档位 │
                       │  3. 调用模型                 │
                       │  4. JSON / 业务校验          │──失败──▶ 升级下一档
                       │  5. 校验通过后回填缓存       │
                       └──────────────┬───────────────┘
                                      │
                   ┌──────────────────┼──────────────────┐
                   ▼                  ▼                  ▼
              LlmClient          SemanticCache       MetricsCollector
         Fake / OpenAI 兼容    exact + cosine + TTL   token / 成本 / P95
```

## 核心设计

### 1. 缓存 key 必须带“指纹”

```java
namespace + promptVersion + taskType + normalizedQuestion
```

- `tenantId`：不同租户绝不共享缓存，避免数据越权
- `promptVersion`：prompt 改了必须失效，否则会返回旧口径答案
- `taskType + requireJson`：同一个问题做“FAQ 回答”和“意图分类”，答案不同

### 2. 两级命中

1. 先查精确索引（归一化后的字符串），命中率最高、成本最低
2. 再在同一租户内做余弦相似度扫描，超过阈值才算命中

演示版用 `HashingEmbedder`（词典最长匹配 + 词频哈希），零依赖、可离线跑。
生产替换成 `text-embedding-3-small` / `bge-m3` 即可，`Embedder` 接口不需要改。

### 3. 缓存治理

- TTL：默认 24h，按条目惰性过期
- LRU：按租户限制条目数，避免内存无限增长
- 档位约束：缓存里是 LITE 的回答，REASONING 请求不会直接复用
- 只缓存“校验通过”的回答，失败输出不污染缓存

### 4. 路由 + 校验 + 升级

```java
FAQ / CLASSIFY          -> LITE
EXTRACT / WRITING       -> STANDARD
REASONING               -> PRO
```

便宜模型输出没通过 JSON 校验时，自动升级到下一档；网络错误在同一档位重试一次。
`maxTier` 是硬上限，`maxCostUsd` 与 `BudgetGuard` 是成本护栏。

### 5. 可观测

每次运行输出：LLM 调用数、各档位调用数、精确/语义命中、无效输出、升级次数、
token 用量、成本、节省成本、P50/P95、有效回答率。

## 接入真实模型

```bash
export OPENAI_API_KEY=sk-...
export OPENAI_BASE_URL=https://api.openai.com/v1   # 也可换成 DeepSeek / 通义 / vLLM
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
        new BudgetGuard(5.0),                 // 整批最多 5 美元
        PriceBook.defaultBook(),
        new JsonOutputValidator(Set.of("退款", "发票", "物流", "账号")),
        new MetricsCollector());

LlmResponse response = llm.ask(LlmRequest.faq("tenant-a", "如何申请退款"));
```

换成真实 embedding 只需实现 `Embedder`：

```java
public final class BgeEmbedder implements Embedder {
    public String normalize(String text) { return QueryNormalizer.normalize(text); }
    public float[] embed(String text) { /* 调 embedding API / 本地模型 */ }
    public int dimension() { return 1024; }
}
```

## 生产化清单

- [ ] 向量索引换成 Redis + pgvector / Milvus，不要把全量向量放 JVM 堆
- [ ] embedding 模型版本写进缓存 key，模型升级时整体失效
- [ ] 用真实流量采样标注“同义 / 不同义”对，按业务扫阈值；不要照抄 0.85
- [ ] 高客诉风险场景（退款、合规）不要只靠 JSON 校验，加规则或 LLM Judge
- [ ] 缓存命中也要记录“命中来源 + 相似度 + 原始问题”，方便审计与回滚
- [ ] 设置租户级 TTL：价格、政策类问题用短 TTL
- [ ] 监控：命中率、误命中投诉率、升级率、各档位 token、P95、单请求成本

## 关于基准的诚实说明

- 负载是**合成**的：240 次高频 FAQ（40 个问题 × 3 种写法 × 2 次）+ 360 次长尾一次性问题
- 延迟是 `FakeLlmClient` 按档位设定的**模拟值**（LITE 110-160ms / STANDARD 280-370ms / PRO 650-810ms），不是线上实测
- 成本按 token 估算与示例价目表计算，真实价格请替换 `PriceBook`
- “有效回答率”只代表 JSON 结构校验通过，不代表语义正确；这也是 0.85 阈值存在的原因
- 你的业务重复率、价差、embedding 质量不同，结果会变；请用 `WorkloadGenerator` 换成自己的采样再跑

## 目录结构

```
src/main/java/io/github/zhoubiao188/llmrouter/
├── LlmRequest / LlmResponse / ModelTier / TaskType
├── ReliableLlm                  # 编排：缓存 -> 路由 -> 校验 -> 升级
├── SemanticCache                # 精确 + 语义、TTL、LRU、租户隔离
├── HashingEmbedder              # 零依赖演示 embedding
├── QueryNormalizer              # 归一化 / 同义词映射
├── ModelRouter / BudgetGuard    # 路由与成本护栏
├── JsonOutputValidator          # JSON 结构校验
├── FakeLlmClient                # 确定性演示客户端
├── OpenAiCompatibleClient       # 真实模型接入
├── MiniJson                     # 零依赖 JSON 解析
└── bench/                       # 负载生成与基准
```

## License

MIT
