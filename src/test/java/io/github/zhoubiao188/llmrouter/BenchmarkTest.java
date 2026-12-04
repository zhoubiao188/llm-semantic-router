package io.github.zhoubiao188.llmrouter;

import io.github.zhoubiao188.llmrouter.bench.WorkloadGenerator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

class BenchmarkTest {

    @Test
    void optimizedPipelineCutsCostAndKeepsQuality() {
        List<LlmRequest> workload = WorkloadGenerator.generate(600, 20261204L);

        MetricsCollector baselineMetrics = run(workload, ModelTier.PRO, false);
        MetricsCollector optimizedMetrics = run(workload, null, true);

        double costRatio = optimizedMetrics.snapshot().costUsd() / baselineMetrics.snapshot().costUsd();
        assertTrue(costRatio < 0.15, "cost should drop by at least 85%, actual ratio=" + costRatio);
        assertTrue(optimizedMetrics.snapshot().cacheHitRate() > 0.30);
        assertTrue(optimizedMetrics.snapshot().validRate() > 0.99);
        assertTrue(optimizedMetrics.snapshot().proCalls() < 20);
        assertTrue(optimizedMetrics.snapshot().exactHits() > 0);
        assertTrue(optimizedMetrics.snapshot().semanticHits() > 0);
    }

    @Test
    void routerAloneAlsoCutsCost() {
        List<LlmRequest> workload = WorkloadGenerator.generate(300, 7L);
        MetricsCollector baseline = run(workload, ModelTier.PRO, false);
        MetricsCollector routed = run(workload, null, false);

        assertTrue(routed.snapshot().costUsd() < baseline.snapshot().costUsd() * 0.25);
        assertTrue(routed.snapshot().validRate() > 0.99);
    }

    private static MetricsCollector run(List<LlmRequest> workload, ModelTier fixedTier, boolean cacheEnabled) {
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
        return metrics;
    }
}
