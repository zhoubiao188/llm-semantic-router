package io.github.zhoubiao188.llmrouter;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiCompatibleClientTest {

    private HttpServer server;
    private final AtomicReference<String> capturedBody = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String body = "{\"choices\":[{\"message\":{\"role\":\"assistant\","
                    + "\"content\":\"{\\\"intent\\\":\\\"退款\\\",\\\"answer\\\":\\\"1-3 个工作日退回\\\"}\"}}],"
                    + "\"usage\":{\"prompt_tokens\":42,\"completion_tokens\":17}}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void callsOpenAiCompatibleEndpointAndParsesUsage() {
        int port = server.getAddress().getPort();
        OpenAiCompatibleClient client = new OpenAiCompatibleClient(
                "http://127.0.0.1:" + port + "/v1",
                "test-key",
                Map.of(ModelTier.LITE, "model-lite",
                        ModelTier.STANDARD, "model-std",
                        ModelTier.PRO, "model-pro"),
                Duration.ofSeconds(5));

        LlmResponse response = client.complete(LlmRequest.faq("tenant-a", "如何申请退款"), ModelTier.LITE);

        assertEquals("{\"intent\":\"退款\",\"answer\":\"1-3 个工作日退回\"}", response.text());
        assertEquals("model-lite", response.model());
        assertEquals(ModelTier.LITE, response.tier());
        assertEquals(42, response.inputTokens());
        assertEquals(17, response.outputTokens());
        assertTrue(capturedBody.get().contains("\"model\":\"model-lite\""));
        assertTrue(capturedBody.get().contains("如何申请退款"));
    }

    @Test
    void non2xxBecomesLlmException() throws IOException {
        HttpServer failing = null;
        try {
            failing = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            failing.createContext("/v1/chat/completions", exchange -> {
                byte[] body = "{\"error\":\"quota exceeded\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(429, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            failing.start();

            OpenAiCompatibleClient client = new OpenAiCompatibleClient(
                    "http://127.0.0.1:" + failing.getAddress().getPort() + "/v1",
                    "test-key",
                    Map.of(ModelTier.LITE, "m", ModelTier.STANDARD, "m", ModelTier.PRO, "m"),
                    Duration.ofSeconds(5));

            assertThrows(LlmException.class,
                    () -> client.complete(LlmRequest.faq("tenant-a", "如何申请退款"), ModelTier.LITE));
        } finally {
            if (failing != null) {
                failing.stop(0);
            }
        }
    }
}
