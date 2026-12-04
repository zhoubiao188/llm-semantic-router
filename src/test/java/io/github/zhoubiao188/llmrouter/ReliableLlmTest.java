package io.github.zhoubiao188.llmrouter;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReliableLlmTest {

    private static final String VALID = "{\"intent\":\"退款\",\"answer\":\"1-3 个工作日原路退回\"}";
    private static final String INVALID = "{\"intent\":\"退款\"}";

    @Test
    void escalatesWhenCheapModelOutputIsInvalidAndCachesOnlyValidAnswer() {
        ScriptedClient client = new ScriptedClient();
        client.output = tier -> tier == ModelTier.LITE ? INVALID : VALID;
        MetricsCollector metrics = new MetricsCollector();
        ReliableLlm llm = llm(client, cache(0.85), metrics, 10.0);

        LlmResponse first = llm.ask(LlmRequest.faq("tenant-a", "如何申请退款"));

        assertEquals(ModelTier.STANDARD, first.tier());
        assertEquals(VALID, first.text());
        assertEquals(List.of(ModelTier.LITE, ModelTier.STANDARD), client.calls);
        assertEquals(1, metrics.snapshot().escalations());
        assertEquals(1, metrics.snapshot().invalidOutputs());
        assertEquals(1.0, metrics.snapshot().validRate(), 1e-9);

        int callsAfterFirst = client.calls.size();
        LlmResponse second = llm.ask(LlmRequest.faq("tenant-a", "退款怎么申请"));

        assertTrue(second.fromCache());
        assertEquals(callsAfterFirst, client.calls.size(), "cache hit must not call the model");
        assertEquals(2, metrics.snapshot().requests());
        assertEquals(1, metrics.snapshot().cacheHits());
        assertTrue(metrics.snapshot().savedUsd() > 0);
    }

    @Test
    void retriesSameTierOnceThenSucceeds() {
        AtomicInteger attempts = new AtomicInteger();
        LlmClient client = (request, tier) -> {
            if (attempts.incrementAndGet() == 1) {
                throw new LlmException("timeout");
            }
            return response(VALID, tier);
        };
        MetricsCollector metrics = new MetricsCollector();
        ReliableLlm llm = llm(client, cache(0.85), metrics, 10.0);

        LlmResponse result = llm.ask(LlmRequest.faq("tenant-a", "如何申请退款"));

        assertEquals(ModelTier.LITE, result.tier());
        assertEquals(2, attempts.get());
        assertEquals(1, metrics.snapshot().transportErrors());
        assertEquals(0, metrics.snapshot().escalations());
    }

    @Test
    void stopsAtMaxTierAndReportsFailure() {
        ScriptedClient client = new ScriptedClient();
        client.output = tier -> INVALID;
        MetricsCollector metrics = new MetricsCollector();
        ReliableLlm llm = llm(client, cache(0.85), metrics, 10.0);

        LlmRequest request = LlmRequest.faq("tenant-a", "如何申请退款").withMaxTier(ModelTier.LITE);
        LlmResponse result = llm.ask(request);

        assertEquals(ModelTier.LITE, result.tier());
        assertEquals(List.of(ModelTier.LITE), client.calls);
        assertEquals(1, metrics.snapshot().failures());
        assertEquals(0.0, metrics.snapshot().validRate(), 1e-9);
    }

    @Test
    void rejectsCallWhenEstimateExceedsPerRequestCap() {
        ScriptedClient client = new ScriptedClient();
        client.output = tier -> VALID;
        MetricsCollector metrics = new MetricsCollector();
        ReliableLlm llm = llm(client, cache(0.85), metrics, 10.0);

        LlmRequest request = LlmRequest.faq("tenant-a", "如何申请退款").withMaxCostUsd(1e-9);

        assertThrows(LlmException.class, () -> llm.ask(request));
        assertTrue(client.calls.isEmpty());
        assertEquals(1, metrics.snapshot().failures());
    }

    @Test
    void cacheIsTenantIsolated() {
        ScriptedClient client = new ScriptedClient();
        client.output = tier -> VALID;
        MetricsCollector metrics = new MetricsCollector();
        ReliableLlm llm = llm(client, cache(0.85), metrics, 10.0);

        llm.ask(LlmRequest.faq("tenant-a", "如何申请退款"));
        int calls = client.calls.size();
        llm.ask(LlmRequest.faq("tenant-b", "如何申请退款"));

        assertFalse(client.calls.size() == calls, "different tenants must not share cache entries");
    }

    private static ReliableLlm llm(LlmClient client, SemanticCache cache, MetricsCollector metrics, double budget) {
        return new ReliableLlm(
                client,
                cache,
                new ModelRouter(),
                new BudgetGuard(budget),
                PriceBook.defaultBook(),
                new JsonOutputValidator(Set.of("退款", "发票", "物流")),
                metrics);
    }

    private static SemanticCache cache(double threshold) {
        return new SemanticCache(100, Duration.ofHours(1), threshold,
                Clock.systemUTC(), new HashingEmbedder());
    }

    private static LlmResponse response(String text, ModelTier tier) {
        return new LlmResponse(text, "model-" + tier, tier, 20, 10, 100, false);
    }

    private static final class ScriptedClient implements LlmClient {
        final List<ModelTier> calls = new ArrayList<>();
        java.util.function.Function<ModelTier, String> output = tier -> VALID;

        @Override
        public LlmResponse complete(LlmRequest request, ModelTier tier) {
            calls.add(tier);
            return response(output.apply(tier), tier);
        }
    }
}
