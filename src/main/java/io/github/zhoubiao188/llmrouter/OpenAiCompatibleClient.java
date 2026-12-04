package io.github.zhoubiao188.llmrouter;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容的 /chat/completions 客户端（OpenAI、DeepSeek、通义、vLLM 等均可）。
 *
 * <p>环境变量：</p>
 * <pre>
 * OPENAI_BASE_URL      默认 https://api.openai.com/v1
 * OPENAI_API_KEY       必填
 * OPENAI_MODEL_LITE    默认 gpt-4o-mini
 * OPENAI_MODEL_STANDARD默认 gpt-4o
 * OPENAI_MODEL_PRO     默认 gpt-4.1
 * </pre>
 */
public final class OpenAiCompatibleClient implements LlmClient {

    private final String baseUrl;
    private final String apiKey;
    private final Map<ModelTier, String> models;
    private final Duration timeout;
    private final HttpClient http;

    public OpenAiCompatibleClient(String baseUrl,
                                  String apiKey,
                                  Map<ModelTier, String> models,
                                  Duration timeout) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.apiKey = apiKey;
        this.models = Map.copyOf(models);
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    public static OpenAiCompatibleClient fromEnv() {
        String baseUrl = env("OPENAI_BASE_URL", "https://api.openai.com/v1");
        String apiKey = System.getenv("OPENAI_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("OPENAI_API_KEY is required");
        }
        Map<ModelTier, String> models = new LinkedHashMap<>();
        models.put(ModelTier.LITE, env("OPENAI_MODEL_LITE", "gpt-4o-mini"));
        models.put(ModelTier.STANDARD, env("OPENAI_MODEL_STANDARD", "gpt-4o"));
        models.put(ModelTier.PRO, env("OPENAI_MODEL_PRO", "gpt-4.1"));
        return new OpenAiCompatibleClient(baseUrl, apiKey, models, Duration.ofSeconds(30));
    }

    @Override
    public LlmResponse complete(LlmRequest request, ModelTier tier) {
        String model = models.get(tier);
        if (model == null) {
            throw new LlmException("no model configured for tier " + tier);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("temperature", 0.2);
        body.put("max_tokens", 400);
        body.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt(request)),
                Map.of("role", "user", "content", request.question())));

        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/chat/completions"))
                .timeout(timeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(MiniJson.stringify(body), StandardCharsets.UTF_8))
                .build();

        long start = System.nanoTime();
        HttpResponse<String> response;
        try {
            response = http.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new LlmException("HTTP request failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException("HTTP request interrupted", e);
        }
        long latencyMs = (System.nanoTime() - start) / 1_000_000L;

        if (response.statusCode() / 100 != 2) {
            String preview = response.body() == null ? "" : response.body().substring(0, Math.min(300, response.body().length()));
            throw new LlmException("HTTP " + response.statusCode() + ": " + preview);
        }

        try {
            Map<String, Object> root = MiniJson.asObject(MiniJson.parse(response.body()));
            List<Object> choices = MiniJson.asArray(root.get("choices"));
            if (choices.isEmpty()) {
                throw new LlmException("empty choices");
            }
            Map<String, Object> first = MiniJson.asObject(choices.get(0));
            Map<String, Object> message = MiniJson.asObject(first.get("message"));
            String content = MiniJson.getString(message, "content", "");

            Map<String, Object> usage = root.get("usage") instanceof Map<?, ?>
                    ? MiniJson.asObject(root.get("usage"))
                    : Map.of();
            int inputTokens = MiniJson.getInt(usage, "prompt_tokens",
                    TokenEstimator.estimate(request.question()) + 160);
            int outputTokens = MiniJson.getInt(usage, "completion_tokens",
                    TokenEstimator.estimate(content));

            if (content.isBlank()) {
                throw new LlmException("empty content");
            }
            return new LlmResponse(content, model, tier, inputTokens, outputTokens, latencyMs, false);
        } catch (IllegalArgumentException e) {
            throw new LlmException("invalid response JSON: " + e.getMessage(), e);
        }
    }

    private static String systemPrompt(LlmRequest request) {
        if (request.requireJson()) {
            return "你是企业客服助手。只输出 JSON 对象，格式为 "
                    + "{\"intent\":\"意图\",\"answer\":\"答案\"}，不要输出 Markdown 代码块或多余解释。";
        }
        return "你是企业客服助手，请用简洁的中文回答用户问题。";
    }

    private static String env(String key, String defaultValue) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
