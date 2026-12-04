package io.github.zhoubiao188.llmrouter;

/**
 * 一次模型调用的结果。latencyMs 在演示客户端中为模拟延迟，真实客户端中为实际耗时。
 */
public record LlmResponse(
        String text,
        String model,
        ModelTier tier,
        int inputTokens,
        int outputTokens,
        long latencyMs,
        boolean fromCache) {

    public LlmResponse withLatency(long newLatencyMs) {
        return new LlmResponse(text, model, tier, inputTokens, outputTokens, newLatencyMs, fromCache);
    }

    public LlmResponse asCached() {
        return new LlmResponse(text, model, tier, inputTokens, outputTokens, latencyMs, true);
    }
}
