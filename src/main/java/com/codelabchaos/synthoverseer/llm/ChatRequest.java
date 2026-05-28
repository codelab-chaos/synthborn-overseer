package com.codelabchaos.synthoverseer.llm;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Objects;

/**
 * OpenAI-compatible chat completion request, narrowed to the fields SynthOverseer cares
 * about. {@code temperature} and {@code maxTokens} are nullable — leave them unset and the
 * upstream provider applies its own defaults.
 *
 * <p>{@code toolsJson}, if non-null, is the literal JSON array we inject into the request's
 * {@code tools} field (built by {@link com.codelabchaos.synthoverseer.tools.ToolRegistry#toolsJsonForRequest}).
 * Passing {@code null} or {@code "[]"} omits the field entirely so providers that don't
 * support tool-calls still work.
 */
public record ChatRequest(
        @Nonnull String model,
        @Nonnull List<ChatMessage> messages,
        @Nullable Double temperature,
        @Nullable Integer maxTokens,
        @Nullable String toolsJson) {

    public ChatRequest {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(messages, "messages");
        if (model.isBlank()) {
            throw new IllegalArgumentException("model cannot be blank");
        }
        messages = List.copyOf(messages);
        if (messages.isEmpty()) {
            throw new IllegalArgumentException("messages cannot be empty");
        }
        if (temperature != null && (temperature < 0.0 || temperature > 2.0)) {
            throw new IllegalArgumentException("temperature must be in [0.0, 2.0], got " + temperature);
        }
        if (maxTokens != null && maxTokens <= 0) {
            throw new IllegalArgumentException("maxTokens must be positive when set, got " + maxTokens);
        }
    }

    /** Backwards-compatible four-arg constructor: no tools advertised. */
    public ChatRequest(@Nonnull String model,
                       @Nonnull List<ChatMessage> messages,
                       @Nullable Double temperature,
                       @Nullable Integer maxTokens) {
        this(model, messages, temperature, maxTokens, null);
    }

    /** Common single-turn shape: one system prompt followed by one user prompt. No tools. */
    @Nonnull
    public static ChatRequest singleTurn(@Nonnull String model,
                                         @Nonnull String systemPrompt,
                                         @Nonnull String userPrompt) {
        return new ChatRequest(model,
                List.of(ChatMessage.system(systemPrompt), ChatMessage.user(userPrompt)),
                null, null, null);
    }

    /** Return a copy of this request with a different message list (same other fields). */
    @Nonnull
    public ChatRequest withMessages(@Nonnull List<ChatMessage> newMessages) {
        return new ChatRequest(model, newMessages, temperature, maxTokens, toolsJson);
    }

    /**
     * Return a copy of this request with tool advertisement stripped. Used by the pipeline's
     * tool-cap fallback to force the model to emit a text answer: without {@code tools[]} or
     * {@code tool_choice} in the request, the model can only respond with content.
     */
    @Nonnull
    public ChatRequest withoutTools() {
        return new ChatRequest(model, messages, temperature, maxTokens, null);
    }
}
