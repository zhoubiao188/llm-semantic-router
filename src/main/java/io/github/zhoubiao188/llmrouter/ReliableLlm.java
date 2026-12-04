package io.github.zhoubiao188.llmrouter;

import java.util.Optional;

/**
 * 请求编排：缓存 -> 路由 -> 调用 -> 校验 -> 升级 -> 回填缓存。
 *
 * <p>几个关键点：</p>
 * <ul>
 *   <li>缓存先于路由，命中后成本为 0；</li>
 *   <li>低成本模型输出未通过校验时逐级升级，最多升到 PRO；</li>
 *   <li>网络错误在同一档位重试一次，再升级；</li>
 *   <li>每次调用前后都做预算估算与记账；</li>
 *   <li>只有校验通过的回答才写入缓存，避免污染。</li>
 * </ul>
 */
public final class ReliableLlm {

    private final LlmClient client;
    private final SemanticCache cache;
    private final ModelRouter router;
    private final BudgetGuard budget;
    private final PriceBook prices;
    private final ResponseValidator validator;
    private final MetricsCollector metrics;

    public ReliableLlm(LlmClient client,
                       SemanticCache cache,
                       ModelRouter router,
                       BudgetGuard budget,
                       PriceBook prices,
                       ResponseValidator validator,
                       MetricsCollector metrics) {
        this.client = client;
        this.cache = cache;
        this.router = router;
        this.budget = budget;
        this.prices = prices;
        this.validator = validator;
        this.metrics = metrics;
    }

    public LlmResponse ask(LlmRequest request) {
        metrics.requestStarted();

        String taskKey = request.taskType().name() + (request.requireJson() ? ":json" : ":text");
        ModelTier minCachedTier = request.taskType() == TaskType.REASONING
                ? ModelTier.STANDARD
                : ModelTier.LITE;

        Optional<SemanticCache.Hit> hit = cache.get(
                request.tenantId(), request.promptVersion(), taskKey, request.question(), minCachedTier);
        if (hit.isPresent()) {
            SemanticCache.Hit cacheHit = hit.get();
            metrics.cacheHit(cacheHit.exact());
            metrics.savedCost(prices.costUsd(
                    cacheHit.response().tier(),
                    cacheHit.response().inputTokens(),
                    cacheHit.response().outputTokens()));
            metrics.success();
            metrics.requestFinished(2L);
            return cacheHit.response().asCached().withLatency(2L);
        }

        ModelTier tier = router.initialTier(request);
        LlmResponse last = null;
        String lastReason = "no tier available";
        long totalLatencyMs = 0L;

        while (tier != null) {
            double estimatedCost = prices.estimateCostUsd(tier, request);
            if (!budget.canAfford(estimatedCost, request.maxCostUsd())) {
                lastReason = "budget cap exceeded (estimate=$" + String.format("%.6f", estimatedCost) + ")";
                break;
            }

            boolean retried = false;
            while (true) {
                try {
                    LlmResponse response = client.complete(request, tier);
                    double cost = prices.costUsd(tier, response.inputTokens(), response.outputTokens());
                    budget.record(cost);
                    metrics.llmCalled(response);
                    metrics.cost(cost);
                    totalLatencyMs += response.latencyMs();
                    last = response;

                    ResponseValidator.ValidationResult result = validator.validate(request, response);
                    if (result.valid()) {
                        cache.put(request.tenantId(), request.promptVersion(), taskKey,
                                request.question(), response);
                        metrics.success();
                        metrics.requestFinished(totalLatencyMs);
                        return response.withLatency(totalLatencyMs);
                    }

                    metrics.invalidOutput();
                    lastReason = result.reason();
                    break;
                } catch (LlmException e) {
                    metrics.transportError();
                    lastReason = e.getMessage();
                    if (!retried) {
                        retried = true;
                        continue;
                    }
                    break;
                }
            }

            ModelTier next = tier.next();
            if (next == null || next.ordinal() > request.maxTier().ordinal()) {
                tier = null;
            } else {
                metrics.escalation();
                tier = next;
            }
        }

        metrics.failure();
        metrics.requestFinished(totalLatencyMs);
        if (last == null) {
            throw new LlmException("all tiers failed: " + lastReason);
        }
        return last.withLatency(totalLatencyMs);
    }
}
