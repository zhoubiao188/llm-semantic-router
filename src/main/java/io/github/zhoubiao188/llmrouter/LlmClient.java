package io.github.zhoubiao188.llmrouter;

/**
 * 模型客户端抽象。演示用 FakeLlmClient，生产用 OpenAiCompatibleClient。
 */
public interface LlmClient {

    LlmResponse complete(LlmRequest request, ModelTier tier);
}
