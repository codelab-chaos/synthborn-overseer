package com.codelabchaos.synthoverseer.llm;

import javax.annotation.Nonnull;
import java.util.Objects;

/**
 * Single message in an OpenAI-compatible chat conversation. Roles follow the standard
 * vocabulary ("system", "user", "assistant", "tool"); validation here is intentionally loose
 * so a future tool-call layer doesn't need a new type.
 */
public record ChatMessage(@Nonnull String role, @Nonnull String content) {
    public ChatMessage {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(content, "content");
        if (role.isBlank()) {
            throw new IllegalArgumentException("role cannot be blank");
        }
    }

    @Nonnull
    public static ChatMessage system(@Nonnull String content) {
        return new ChatMessage("system", content);
    }

    @Nonnull
    public static ChatMessage user(@Nonnull String content) {
        return new ChatMessage("user", content);
    }

    @Nonnull
    public static ChatMessage assistant(@Nonnull String content) {
        return new ChatMessage("assistant", content);
    }
}
