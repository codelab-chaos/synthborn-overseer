package com.codelabchaos.synthoverseer.llm;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.tools.ToolCall;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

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

    private static final Logger LOG = Logger.getLogger(OpenAiClient.class.getName());
    private static final AtomicLong CALL_COUNTER = new AtomicLong();
    /** Maximum body length to log in full. Bodies longer than this get a head+length summary. */
    private static final int LOG_BODY_LIMIT = 4096;
    /** Backoff before a single retry when the provider returns an empty 200 envelope. */
    private static final long EMPTY_RETRY_BACKOFF_MS = 400L;

    private final HttpClient http;
    private final URI endpoint;
    private final String apiKey;
    private final Duration timeout;
    /**
     * Literal JSON object for OpenRouter's {@code provider} routing field, or {@code null}
     * to omit it. Built once from config — identical on every request, which is the point:
     * pinning the upstream keeps the per-provider KV cache warm across tool-loop rounds.
     */
    @Nullable
    private final String providerJson;

    OpenAiClient(@Nonnull HttpClient http, @Nonnull URI endpoint, @Nonnull String apiKey, @Nonnull Duration timeout) {
        this(http, endpoint, apiKey, timeout, null);
    }

    OpenAiClient(@Nonnull HttpClient http, @Nonnull URI endpoint, @Nonnull String apiKey, @Nonnull Duration timeout,
                 @Nullable String providerJson) {
        this.http = http;
        this.endpoint = endpoint;
        this.apiKey = apiKey;
        this.timeout = timeout;
        this.providerJson = providerJson;
    }

    @Nonnull
    public static Optional<LlmClient> fromConfig(@Nonnull OverseerConfig config) {
        if (config.isStubMode()) return Optional.empty();
        URI endpoint = chatCompletionsUri(config.baseUrl());
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        String providerJson = buildProviderJson(config.providerOrder(), config.allowFallbacks());
        return Optional.of(new OpenAiClient(http, endpoint, config.apiKey(),
                Duration.ofMillis(config.timeoutMs()), providerJson));
    }

    /**
     * Build OpenRouter's {@code provider} routing object from config, or {@code null} when
     * there's nothing to pin (no order + fallbacks allowed = OpenRouter's default behavior,
     * so we omit the field to keep the request body unchanged from before this feature).
     */
    @Nullable
    static String buildProviderJson(@Nonnull List<String> order, boolean allowFallbacks) {
        if (order.isEmpty() && allowFallbacks) return null;
        StringBuilder sb = new StringBuilder(64).append('{');
        if (!order.isEmpty()) {
            sb.append("\"order\":[");
            for (int i = 0; i < order.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append('"').append(Json.escape(order.get(i))).append('"');
            }
            sb.append("],");
        }
        sb.append("\"allow_fallbacks\":").append(allowFallbacks).append('}');
        return sb.toString();
    }

    @Nonnull
    static URI chatCompletionsUri(@Nonnull String baseUrl) {
        String trimmed = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return URI.create(trimmed + "/chat/completions");
    }

    @Override
    @Nonnull
    public ChatResponse chat(@Nonnull ChatRequest request) {
        long callId = CALL_COUNTER.incrementAndGet();
        try {
            return attemptChat(callId, request, /*attempt*/ 1);
        } catch (EmptyResponseException first) {
            // Single retry on the empty-envelope failure mode (observed from
            // OpenRouter/GMICloud upstream). Same callId so the [llm #N] log lines stay
            // grouped; the attempt= field disambiguates the two POSTs.
            LOG.warning("[llm #" + callId + "] empty-response retry triggered: " + first.getMessage());
            try {
                Thread.sleep(EMPTY_RETRY_BACKOFF_MS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new LlmClientException("LLM retry interrupted", ie);
            }
            return attemptChat(callId, request, /*attempt*/ 2);
        }
    }

    @Nonnull
    private ChatResponse attemptChat(long callId, @Nonnull ChatRequest request, int attempt) {
        String body = encodeRequest(request, providerJson);

        LOG.info("[llm #" + callId + "/" + attempt + "] -> POST " + endpoint
                + " model=" + request.model()
                + " messages=" + request.messages().size()
                + " body-bytes=" + body.length()
                + " timeout=" + timeout.toMillis() + "ms"
                + " auth=" + (apiKey.isBlank() ? "none" : "Bearer(" + apiKey.length() + " chars)"));
        if (LOG.isLoggable(Level.FINE)) {
            LOG.fine("[llm #" + callId + "/" + attempt + "] request body: " + summarize(body));
        } else {
            LOG.info("[llm #" + callId + "/" + attempt + "] request body: " + summarize(body));
        }

        HttpResponse<String> response;
        long t0 = System.currentTimeMillis();
        try {
            response = http.send(b(body), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            long elapsed = System.currentTimeMillis() - t0;
            LOG.log(Level.WARNING, "[llm #" + callId + "/" + attempt + "] <- I/O failure after " + elapsed + "ms calling " + endpoint, e);
            throw new LlmClientException("HTTP I/O failure calling " + endpoint + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            long elapsed = System.currentTimeMillis() - t0;
            Thread.currentThread().interrupt();
            LOG.log(Level.WARNING, "[llm #" + callId + "/" + attempt + "] <- interrupted after " + elapsed + "ms", e);
            throw new LlmClientException("LLM call interrupted", e);
        }

        long elapsed = System.currentTimeMillis() - t0;
        String respBody = response.body();
        LOG.info("[llm #" + callId + "/" + attempt + "] <- HTTP " + response.statusCode()
                + " in " + elapsed + "ms"
                + " resp-bytes=" + (respBody == null ? 0 : respBody.length()));
        LOG.info("[llm #" + callId + "/" + attempt + "] response body: " + summarize(respBody));

        try {
            ChatResponse decoded = decodeResponse(response);
            LOG.info("[llm #" + callId + "/" + attempt + "] decoded ok"
                    + " model=" + decoded.model()
                    + " finish=" + decoded.finishReason()
                    + " content-len=" + decoded.content().length());
            return decoded;
        } catch (LlmClientException e) {
            LOG.log(Level.WARNING, "[llm #" + callId + "/" + attempt + "] decode failure: " + e.getMessage());
            throw e;
        }
    }

    @Nonnull
    private HttpRequest b(@Nonnull String body) {
        HttpRequest.Builder b = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (!apiKey.isBlank()) b.header("Authorization", "Bearer " + apiKey);
        return b.build();
    }

    private static String summarize(String body) {
        if (body == null) return "<null>";
        if (body.length() <= LOG_BODY_LIMIT) return body;
        return body.substring(0, LOG_BODY_LIMIT) + "… [+" + (body.length() - LOG_BODY_LIMIT) + " more]";
    }

    @Nonnull
    static String encodeRequest(@Nonnull ChatRequest request) {
        return encodeRequest(request, null);
    }

    @Nonnull
    static String encodeRequest(@Nonnull ChatRequest request, @Nullable String providerJson) {
        StringBuilder json = new StringBuilder();
        json.append("{\"model\":\"").append(Json.escape(request.model())).append("\"");
        // OpenRouter upstream pinning. Stable across rounds, so it lives next to the model
        // rather than per-message — keeps the cacheable prefix identical each tool-loop round.
        if (providerJson != null && !providerJson.isBlank()) {
            json.append(",\"provider\":").append(providerJson);
        }
        json.append(",\"messages\":[");
        for (int i = 0; i < request.messages().size(); i++) {
            if (i > 0) json.append(',');
            encodeMessage(json, request.messages().get(i));
        }
        json.append(']');
        if (request.temperature() != null) {
            json.append(",\"temperature\":").append(request.temperature());
        }
        if (request.maxTokens() != null) {
            json.append(",\"max_tokens\":").append(request.maxTokens());
        }
        // Advertise tools to the model (and let it choose "auto") only if the registry has any.
        // Empty array would just waste tokens; omit the field entirely.
        String toolsJson = request.toolsJson();
        if (toolsJson != null && !toolsJson.isBlank() && !"[]".equals(toolsJson.trim())) {
            json.append(",\"tools\":").append(toolsJson);
            json.append(",\"tool_choice\":\"auto\"");
        }
        json.append('}');
        return json.toString();
    }

    private static void encodeMessage(@Nonnull StringBuilder json, @Nonnull ChatMessage m) {
        json.append("{\"role\":\"").append(Json.escape(m.role())).append('"');
        // Tool-result messages carry a correlation id back to the assistant's tool_call.
        if (m.toolCallId() != null) {
            json.append(",\"tool_call_id\":\"").append(Json.escape(m.toolCallId())).append('"');
        }
        // OpenAI requires content even when it's empty (for assistant messages with tool_calls).
        json.append(",\"content\":\"").append(Json.escape(m.content())).append('"');
        // Emit tool_calls[] for assistant messages that requested function calls.
        if (m.toolCalls() != null && !m.toolCalls().isEmpty()) {
            json.append(",\"tool_calls\":[");
            for (int i = 0; i < m.toolCalls().size(); i++) {
                if (i > 0) json.append(',');
                ToolCall tc = m.toolCalls().get(i);
                json.append("{\"id\":\"").append(Json.escape(tc.id())).append('"')
                        .append(",\"type\":\"function\"")
                        .append(",\"function\":{")
                        .append("\"name\":\"").append(Json.escape(tc.name())).append('"')
                        .append(",\"arguments\":\"").append(Json.escape(tc.argumentsJson())).append('"')
                        .append("}}");
            }
            json.append(']');
        }
        json.append('}');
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

        // content may be null when the model emits a tool_calls-only message — that's valid.
        String content = Json.getString(root, "choices/0/message/content");
        String model = Json.getString(root, "model");
        String finishReason = Json.getString(root, "choices/0/finish_reason");
        List<ToolCall> toolCalls = extractToolCalls(root);

        if (content == null && toolCalls.isEmpty()) {
            throw new EmptyResponseException("LLM response missing choices[0].message content (no text and no tool_calls): "
                    + truncate(body));
        }
        if (content == null) content = "";

        return new ChatResponse(content, model, finishReason, false, toolCalls);
    }

    /**
     * Extract OpenAI {@code choices[0].message.tool_calls[]} into our typed records. Empty
     * list when the field is absent or empty — common case for plain text replies.
     */
    @Nonnull
    @SuppressWarnings("unchecked")
    private static List<ToolCall> extractToolCalls(@Nullable Object root) {
        Object node = Json.get(root, "choices/0/message/tool_calls");
        if (!(node instanceof List<?> list) || list.isEmpty()) return List.of();
        List<ToolCall> out = new ArrayList<>(list.size());
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> obj)) continue;
            String id = strOf(obj.get("id"));
            Map<String, Object> fn = (Map<String, Object>) obj.get("function");
            if (fn == null) continue;
            String name = strOf(fn.get("name"));
            // Arguments come as a JSON-string on the wire (OpenAI quirk), not a parsed object.
            String args = strOf(fn.get("arguments"));
            if (id == null || name == null) continue;
            out.add(new ToolCall(id, name, args == null ? "{}" : args));
        }
        return out;
    }

    @Nullable
    private static String strOf(@Nullable Object v) {
        return v instanceof String s ? s : null;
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
