package io.github.zhoubiao188.llmrouter;

/**
 * 输出校验。路由升级的触发条件之一：便宜模型的输出没有通过校验。
 * 生产可实现 JSON Schema、业务规则、LLM Judge 等多种校验器。
 */
public interface ResponseValidator {

    ValidationResult validate(LlmRequest request, LlmResponse response);

    record ValidationResult(boolean valid, String reason) {
        public static ValidationResult ok() {
            return new ValidationResult(true, "ok");
        }

        public static ValidationResult fail(String reason) {
            return new ValidationResult(false, reason);
        }
    }
}
