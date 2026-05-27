package com.ccnef.synthoverseer.llm;

import com.ccnef.synthoverseer.config.OverseerConfig;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * OpenAI-compatible chat completions client. Works with LM Studio, OpenRouter, Ollama,
 * llama.cpp servers, and anything else that speaks the {@code POST /chat/completions}
 * shape. Sync, no streaming (Story 2.7 covers that later).
 *
 * <p>Construct via {@link #fromConfig(OverseerConfig)} — returns empty when
 * {@link OverseerConfig#isStubMode()} is true, so the caller can fall back to
 * {@link StubLlmClient} with one line: {@code fromConfig(cfg).orElseGet(StubLlmClient::new)}.
 *
 * <p>All errors surface as {@link LlmClientException} so the command handler has a single
 * exception type to translate into a chat reply.
 */
public final class OpenAiClient implements LlmClient {

    private final HttpClient http;
    private final URI endpoint;
    private final String apiKey;
    private final Duration timeout;

    OpenAiClient(@Nonnull HttpClient http, @Nonnull URI endpoint, @Nonnull String apiKey, @Nonnull Duration timeout) {
        this.http = http;
        this.endpoint = endpoint;
        this.apiKey = apiKey;
        this.timeout = timeout;
    }

    @Nonnull
    public static Optional<LlmClient> fromConfig(@Nonnull OverseerConfig config) {
        if (config.isStubMode()) return Optional.empty();
        URI endpoint = chatCompletionsUri(config.baseUrl());
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        return Optional.of(new OpenAiClient(http, endpoint, config.apiKey(), Duration.ofMillis(config.timeoutMs())));
    }

    @Nonnull
    static URI chatCompletionsUri(@Nonnull String baseUrl) {
        String trimmed = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return URI.create(trimmed + "/chat/completions");
    }

    @Override
    @Nonnull
    public ChatResponse chat(@Nonnull ChatRequest request) {
        String body = encodeRequest(request);
        HttpRequest.Builder b = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (!apiKey.isBlank()) b.header("Authorization", "Bearer " + apiKey);

        HttpResponse<String> response;
        try {
            response = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new LlmClientException("HTTP I/O failure calling " + endpoint + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmClientException("LLM call interrupted", e);
        }

        return decodeResponse(response);
    }

    @Nonnull
    static String encodeRequest(@Nonnull ChatRequest request) {
        StringBuilder json = new StringBuilder();
        json.append("{\"model\":\"").append(Json.escape(request.model())).append("\"");
        json.append(",\"messages\":[");
        for (int i = 0; i < request.messages().size(); i++) {
            if (i > 0) json.append(',');
            ChatMessage m = request.messages().get(i);
            json.append("{\"role\":\"").append(Json.escape(m.role()))
                    .append("\",\"content\":\"").append(Json.escape(m.content())).append("\"}");
        }
        json.append(']');
        if (request.temperature() != null) {
            json.append(",\"temperature\":").append(request.temperature());
        }
        if (request.maxTokens() != null) {
            json.append(",\"max_tokens\":").append(request.maxTokens());
        }
        json.append('}');
        return json.toString();
    }

    @Nonnull
    static ChatResponse decodeResponse(@Nonnull HttpResponse<String> response) {
        int status = response.statusCode();
        String body = response.body();
        if (status < 200 || status >= 300) {
            String upstreamMessage = tryExtractErrorMessage(body);
            throw new LlmClientException("LLM returned HTTP " + status
                    + (upstreamMessage != null ? ": " + upstreamMessage : "")
                    + " (body: " + truncate(body) + ")");
        }

        Object root;
        try {
            root = Json.parse(body);
        } catch (Json.JsonParseException e) {
            throw new LlmClientException("LLM returned malformed JSON: " + e.getMessage(), e);
        }

        String content = Json.getString(root, "choices/0/message/content");
        if (content == null) {
            throw new LlmClientException("LLM response missing choices[0].message.content: " + truncate(body));
        }
        String model = Json.getString(root, "model");
        String finishReason = Json.getString(root, "choices/0/finish_reason");
        return new ChatResponse(content, model, finishReason, false);
    }

    private static String tryExtractErrorMessage(String body) {
        if (body == null || body.isBlank()) return null;
        try {
            Object parsed = Json.parse(body);
            return Json.getString(parsed, "error/message");
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static String truncate(String s) {
        if (s == null) return "<null>";
        return s.length() > 240 ? s.substring(0, 240) + "…" : s;
    }
}
