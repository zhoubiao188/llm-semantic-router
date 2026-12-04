package io.github.zhoubiao188.llmrouter.bench;

import io.github.zhoubiao188.llmrouter.BudgetGuard;
import io.github.zhoubiao188.llmrouter.FakeLlmClient;
import io.github.zhoubiao188.llmrouter.HashingEmbedder;
import io.github.zhoubiao188.llmrouter.JsonOutputValidator;
import io.github.zhoubiao188.llmrouter.LlmRequest;
import io.github.zhoubiao188.llmrouter.MetricsCollector;
import io.github.zhoubiao188.llmrouter.ModelRouter;
import io.github.zhoubiao188.llmrouter.ModelTier;
import io.github.zhoubiao188.llmrouter.PriceBook;
import io.github.zhoubiao188.llmrouter.ReliableLlm;
import io.github.zhoubiao188.llmrouter.SemanticCache;
import io.github.zhoubiao188.llmrouter.Vectors;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 四组对照 + 阈值实验。运行：mvn -q compile exec:java
 *
 * <p>注意：成本按 token 用量与价目表计算；延迟是 FakeLlmClient 按档位设定的模拟值。
 * 这不是某家厂商的真实基准，而是一个可复现的工程验证。</p>
 */
public final class BenchmarkMain {

    private static final int REQUESTS = 600;
    private static final long SEED = 20261204L;

    private BenchmarkMain() {
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.CHINA);
        List<LlmRequest> workload = WorkloadGenerator.generate(REQUESTS, SEED);

        System.out.println("== 负载说明 ==");
        System.out.printf("请求数: %d（高频 FAQ 240 + 长尾一次性 360），租户: tenant-demo%n%n", workload.size());

        Result baselinePro = run("全部 PRO（无缓存）", ModelTier.PRO, false, workload);
        Result baselineStandard = run("默认 STANDARD + 升级（无缓存）", ModelTier.STANDARD, false, workload);
        Result cacheOnly = run("PRO + 语义缓存", ModelTier.PRO, true, workload);
        Result routerOnly = run("分级路由（无缓存）", null, false, workload);
        Result optimized = run("分级路由 + 语义缓存", null, true, workload);

        System.out.println("== 结果（成本按价目表计算，延迟为档位模型值） ==\n");
        System.out.println("| 方案 | LLM 调用 | 缓存命中率 | PRO 调用 | 总成本 USD | 单次成本 USD | P50 ms | P95 ms | 有效回答率 |");
        System.out.println("|---|---:|---:|---:|---:|---:|---:|---:|---:|");
        printRow(baselinePro);
        printRow(baselineStandard);
        printRow(cacheOnly);
        printRow(routerOnly);
        printRow(optimized);

        System.out.println();
        System.out.printf("相对“全部 PRO”基线：成本下降 %.1f%%，P95 延迟下降 %.1f%%。%n",
                reduction(baselinePro.metrics.costUsd(), optimized.metrics.costUsd()),
                reduction(baselinePro.metrics.p95LatencyMs(), optimized.metrics.p95LatencyMs()));
        System.out.printf("相对“全部 STANDARD”基线：成本下降 %.1f%%。%n",
                reduction(baselineStandard.metrics.costUsd(), optimized.metrics.costUsd()));
        System.out.printf("缓存命中拆分：精确 %d 次，语义 %d 次；节省成本约 $%.6f。%n%n",
                optimized.metrics.exactHits(), optimized.metrics.semanticHits(), optimized.metrics.savedUsd());

        printThresholdSweep();
    }

    private static Result run(String name, ModelTier fixedTier, boolean cacheEnabled, List<LlmRequest> workload) {
        SemanticCache cache = cacheEnabled
                ? new SemanticCache(5000, Duration.ofHours(24), 0.85, Clock.systemUTC(), new HashingEmbedder())
                : SemanticCache.disabled();
        MetricsCollector metrics = new MetricsCollector();
        ReliableLlm llm = new ReliableLlm(
                new FakeLlmClient(),
                cache,
                new ModelRouter(fixedTier),
                new BudgetGuard(10.0),
                PriceBook.defaultBook(),
                new JsonOutputValidator(Set.copyOf(WorkloadGenerator.ALLOWED_INTENTS)),
                metrics);

        for (LlmRequest request : workload) {
            llm.ask(request);
        }
        return new Result(name, metrics.snapshot());
    }

    private static void printRow(Result result) {
        MetricsCollector.Snapshot s = result.metrics;
        System.out.printf("| %s | %d | %.1f%% | %d | %.6f | %.6f | %d | %d | %.2f%% |%n",
                result.name,
                s.llmCalls(),
                s.cacheHitRate() * 100,
                s.proCalls(),
                s.costUsd(),
                s.costUsd() / Math.max(1, s.requests()),
                s.p50LatencyMs(),
                s.p95LatencyMs(),
                s.validRate() * 100);
    }

    private static void printThresholdSweep() {
        HashingEmbedder embedder = new HashingEmbedder();
        List<String[]> paraphrase = WorkloadGenerator.paraphrasePairs();
        List<String[]> confusable = WorkloadGenerator.confusablePairs();
        List<String[]> longTail = WorkloadGenerator.confusableLongTailPairs();

        System.out.println("== 阈值实验（同一 Embedder，标注集上扫描） ==\n");
        System.out.println("| 阈值 | 同义问题召回率 | 问答跨意图误命中率 | 长尾同模板误命中率 |");
        System.out.println("|---:|---:|---:|---:|");

        for (double t = 0.60; t <= 0.951; t += 0.05) {
            final double threshold = t;
            long recall = paraphrase.stream()
                    .filter(pair -> similarity(embedder, pair[0], pair[1]) >= threshold)
                    .count();
            long falseHits = confusable.stream()
                    .filter(pair -> similarity(embedder, pair[0], pair[1]) >= threshold)
                    .count();
            long longTailFalseHits = longTail.stream()
                    .filter(pair -> similarity(embedder, pair[0], pair[1]) >= threshold)
                    .count();
            System.out.printf("| %.2f | %.1f%% | %.1f%% | %.1f%% |%n",
                    threshold,
                    recall * 100.0 / paraphrase.size(),
                    falseHits * 100.0 / confusable.size(),
                    longTailFalseHits * 100.0 / longTail.size());
        }
    }

    private static double similarity(HashingEmbedder embedder, String a, String b) {
        return Vectors.cosine(embedder.embed(a), embedder.embed(b));
    }

    private static double reduction(double baseline, double optimized) {
        if (baseline == 0) {
            return 0.0;
        }
        return (1.0 - optimized / baseline) * 100.0;
    }

    private record Result(String name, MetricsCollector.Snapshot metrics) {
    }
}
