package com.codelabchaos.synthoverseer.llm;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Objects;

/**
 * OpenAI-compatible chat completion response. Holds just enough to render a player-facing
 * reply and to log provenance.
 *
 * @param content       the assistant's text content (never null; empty allowed for tool-only replies)
 * @param model         the model id echoed back by the provider, when available
 * @param finishReason  upstream finish reason ("stop", "length", "tool_calls"…), when available
 * @param stub          true when this came from {@link StubLlmClient} rather than a real provider
 */
public record ChatResponse(
        @Nonnull String content,
        @Nullable String model,
        @Nullable String finishReason,
        boolean stub) {
    public ChatResponse {
        Objects.requireNonNull(content, "content");
    }

    @Nonnull
    public static ChatResponse stubResponse(@Nonnull String content) {
        return new ChatResponse(content, "stub", "stub", true);
    }
}
