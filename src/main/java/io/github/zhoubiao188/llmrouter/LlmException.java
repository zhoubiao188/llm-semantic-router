package io.github.zhoubiao188.llmrouter;

/**
 * LLM 调用失败（网络错误、超时、非 2xx、预算超限等）。
 */
public class LlmException extends RuntimeException {
    public LlmException(String message) {
        super(message);
    }

    public LlmException(String message, Throwable cause) {
        super(message, cause);
    }
}
