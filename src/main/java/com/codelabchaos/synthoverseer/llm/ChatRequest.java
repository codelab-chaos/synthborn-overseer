package com.codelabchaos.synthoverseer.llm;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Objects;

/**
 * OpenAI-compatible chat completion request, narrowed to the fields SynthOverseer cares
 * about in v0. {@code temperature} and {@code maxTokens} are nullable — leave them unset
 * and the upstream provider applies its own defaults.
 */
public record ChatRequest(
        @Nonnull String model,
        @Nonnull List<ChatMessage> messages,
        @Nullable Double temperature,
        @Nullable Integer maxTokens) {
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

    /** Common single-turn shape: one system prompt followed by one user prompt. */
    @Nonnull
    public static ChatRequest singleTurn(@Nonnull String model,
                                         @Nonnull String systemPrompt,
                                         @Nonnull String userPrompt) {
        return new ChatRequest(model,
                List.of(ChatMessage.system(systemPrompt), ChatMessage.user(userPrompt)),
                null, null);
    }
}
