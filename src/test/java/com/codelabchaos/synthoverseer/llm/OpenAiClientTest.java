package com.codelabchaos.synthoverseer.llm;

import com.codelabchaos.synthoverseer.config.MapPropertyReader;
import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link OpenAiClient} that stand up an in-process {@link HttpServer} as the
 * fake LLM endpoint. No real network, runs every build. Live-endpoint coverage is in
 * {@code OpenAiClientIntegrationTest}.
 */
class OpenAiClientTest {
    private HttpServer server;
    private int port;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + port + "/v1";
    }

    private OpenAiClient client() {
        OverseerConfig cfg = OverseerConfig.load(new MapPropertyReader(
                Map.of(
                        OverseerConfig.PROP_BASE_URL, baseUrl(),
                        OverseerConfig.PROP_MODEL, "test-model",
                        OverseerConfig.PROP_API_KEY, "sk-test",
                        OverseerConfig.PROP_TIMEOUT_MS, "5000"),
                Map.of()));
        Optional<LlmClient> built = OpenAiClient.fromConfig(cfg);
        assertTrue(built.isPresent(), "live config should produce a real client");
        return (OpenAiClient) built.get();
    }

    @Test
    void fromConfigReturnsEmptyForStubMode() {
        OverseerConfig stubCfg = OverseerConfig.load(MapPropertyReader.empty());
        assertTrue(OpenAiClient.fromConfig(stubCfg).isEmpty(), "stub config → no real client");
    }

    @Test
    void chatCompletionsUriIsBuiltCorrectly() {
        assertEquals(URI.create("http://x/v1/chat/completions"),
                OpenAiClient.chatCompletionsUri("http://x/v1"));
        assertEquals(URI.create("http://x/v1/chat/completions"),
                OpenAiClient.chatCompletionsUri("http://x/v1/"));
    }

    @Test
    void requestEncodingMatchesOpenAiShape() {
        ChatRequest req = new ChatRequest(
                "test-model",
                java.util.List.of(
                        ChatMessage.system("you are kind"),
                        ChatMessage.user("hi")),
                0.5,
                64);
        String body = OpenAiClient.encodeRequest(req);
        assertTrue(body.contains("\"model\":\"test-model\""));
        assertTrue(body.contains("\"role\":\"system\""));
        assertTrue(body.contains("\"content\":\"you are kind\""));
        assertTrue(body.contains("\"role\":\"user\""));
        assertTrue(body.contains("\"content\":\"hi\""));
        assertTrue(body.contains("\"temperature\":0.5"));
        assertTrue(body.contains("\"max_tokens\":64"));
        // No provider routing unless one is supplied — keeps the body identical to pre-feature.
        assertFalse(body.contains("\"provider\""), "one-arg encode must not emit a provider field");
    }

    @Test
    void encodeRequestEmitsProviderRoutingWhenSupplied() {
        ChatRequest req = ChatRequest.singleTurn("test-model", "sys", "hi");
        String providerJson = OpenAiClient.buildProviderJson(
                java.util.List.of("Alibaba", "SiliconFlow"), false);
        assertNotNull(providerJson);
        String body = OpenAiClient.encodeRequest(req, providerJson);
        // provider object sits next to model, before messages, so the cached prefix is stable.
        assertTrue(body.contains("\"provider\":{\"order\":[\"Alibaba\",\"SiliconFlow\"],\"allow_fallbacks\":false}"),
                "body should carry the pinned provider order: " + body);
        assertTrue(body.indexOf("\"provider\"") < body.indexOf("\"messages\""),
                "provider field must precede messages to keep the cacheable prefix identical");
    }

    @Test
    void buildProviderJsonOmittedForOpenRouterDefault() {
        // Empty order + fallbacks allowed == OpenRouter's own default → omit the field entirely.
        assertEquals(null, OpenAiClient.buildProviderJson(java.util.List.of(), true));
        // allow_fallbacks=false alone is still meaningful even without an order list.
        assertEquals("{\"allow_fallbacks\":false}",
                OpenAiClient.buildProviderJson(java.util.List.of(), false));
    }

    @Test
    void successfulCallParsesContentModelAndFinishReason() {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        server.createContext("/v1/chat/completions", exchange -> {
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] out = """
                    {
                      "model": "test-model",
                      "choices": [
                        {"message": {"role": "assistant", "content": "Hello, world!"}, "finish_reason": "stop"}
                      ]
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream o = exchange.getResponseBody()) { o.write(out); }
        });

        ChatResponse r = client().chat(ChatRequest.singleTurn("test-model", "be brief", "ping"));

        assertEquals("Hello, world!", r.content());
        assertEquals("test-model", r.model());
        assertEquals("stop", r.finishReason());
        assertFalse(r.stub());
        assertEquals("Bearer sk-test", capturedAuth.get(), "API key must travel as Bearer token");
        assertNotNull(capturedBody.get());
        assertTrue(capturedBody.get().contains("\"content\":\"ping\""));
    }

    @Test
    void httpErrorSurfacesUpstreamMessage() {
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] out = """
                    {"error": {"message": "invalid api key", "type": "auth_error"}}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(401, out.length);
            try (OutputStream o = exchange.getResponseBody()) { o.write(out); }
        });

        LlmClientException ex = assertThrows(LlmClientException.class,
                () -> client().chat(ChatRequest.singleTurn("test-model", "s", "u")));
        assertTrue(ex.getMessage().contains("401"));
        assertTrue(ex.getMessage().contains("invalid api key"),
                "upstream error message should be surfaced in the exception");
    }

    @Test
    void malformedJsonResponseIsTaggedClearly() {
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] out = "not json at all".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream o = exchange.getResponseBody()) { o.write(out); }
        });

        LlmClientException ex = assertThrows(LlmClientException.class,
                () -> client().chat(ChatRequest.singleTurn("test-model", "s", "u")));
        assertTrue(ex.getMessage().toLowerCase().contains("malformed"),
                "JSON parse failure should be obviously named");
    }

    @Test
    void missingContentFieldIsTreatedAsError() {
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] out = """
                    {"model": "test-model", "choices": []}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream o = exchange.getResponseBody()) { o.write(out); }
        });

        LlmClientException ex = assertThrows(LlmClientException.class,
                () -> client().chat(ChatRequest.singleTurn("test-model", "s", "u")));
        assertTrue(ex.getMessage().contains("missing choices"),
                "missing fields should be explicit, not NPE: " + ex.getMessage());
    }
}
