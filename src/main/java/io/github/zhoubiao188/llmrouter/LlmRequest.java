package io.github.zhoubiao188.llmrouter;

import java.util.Objects;

/**
 * 一次 LLM 调用请求。
 *
 * @param tenantId      租户 ID，缓存按租户隔离
 * @param taskType      任务类型，决定路由档位
 * @param question      用户问题 / prompt
 * @param promptVersion prompt 指纹，prompt 改动后避免命中旧缓存
 * @param requireJson   是否要求结构化 JSON 输出
 * @param maxTier       允许使用的最高档位（成本上限）
 * @param maxCostUsd    单次调用成本上限（USD）
 */
public record LlmRequest(
        String tenantId,
        TaskType taskType,
        String question,
        String promptVersion,
        boolean requireJson,
        ModelTier maxTier,
        double maxCostUsd) {

    public LlmRequest {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(taskType, "taskType");
        Objects.requireNonNull(question, "question");
        if (question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank");
        }
        if (promptVersion == null || promptVersion.isBlank()) {
            promptVersion = "v1";
        }
        if (maxTier == null) {
            maxTier = ModelTier.PRO;
        }
        if (maxCostUsd <= 0) {
            maxCostUsd = 0.01;
        }
    }

    public static LlmRequest faq(String tenantId, String question) {
        return new LlmRequest(tenantId, TaskType.FAQ, question, "faq-v1", true, ModelTier.PRO, 0.01);
    }

    public static LlmRequest of(String tenantId, TaskType taskType, String question, String promptVersion) {
        return new LlmRequest(tenantId, taskType, question, promptVersion, false, ModelTier.PRO, 0.01);
    }

    public LlmRequest withPromptVersion(String version) {
        return new LlmRequest(tenantId, taskType, question, version, requireJson, maxTier, maxCostUsd);
    }

    public LlmRequest withMaxTier(ModelTier tier) {
        return new LlmRequest(tenantId, taskType, question, promptVersion, requireJson, tier, maxCostUsd);
    }

    public LlmRequest withMaxCostUsd(double cost) {
        return new LlmRequest(tenantId, taskType, question, promptVersion, requireJson, maxTier, cost);
    }
}
