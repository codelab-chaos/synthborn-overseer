package com.codelabchaos.synthoverseer.llm;

import com.codelabchaos.synthoverseer.tools.ToolCall;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Single message in an OpenAI-compatible chat conversation. Roles follow the standard
 * vocabulary ({@code system}, {@code user}, {@code assistant}, {@code tool}).
 *
 * <p>{@code toolCalls} is non-null only on assistant messages where the LLM decided to call
 * one or more tools — {@code content} is typically empty in that case. {@code toolCallId} is
 * non-null only on {@code tool}-role messages (the result we send back); it correlates with
 * the {@link ToolCall#id()} from the assistant message that requested the call.
 */
public record ChatMessage(@Nonnull String role,
                          @Nonnull String content,
                          @Nullable List<ToolCall> toolCalls,
                          @Nullable String toolCallId) {

    public ChatMessage {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(content, "content");
        if (role.isBlank()) {
            throw new IllegalArgumentException("role cannot be blank");
        }
        toolCalls = (toolCalls == null) ? null : Collections.unmodifiableList(List.copyOf(toolCalls));
    }

    /** Plain text message — no tool calls attached, no tool-call-id correlation. */
    public ChatMessage(@Nonnull String role, @Nonnull String content) {
        this(role, content, null, null);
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

    /**
     * Assistant message that requested one or more tool calls. {@code content} may be empty
     * (typical) or a small explanatory string.
     */
    @Nonnull
    public static ChatMessage assistantToolCalls(@Nonnull String content, @Nonnull List<ToolCall> toolCalls) {
        return new ChatMessage("assistant", content, toolCalls, null);
    }

    /** Tool-result message paired to a specific assistant tool-call id. */
    @Nonnull
    public static ChatMessage toolResult(@Nonnull String toolCallId, @Nonnull String content) {
        return new ChatMessage("tool", content, null, toolCallId);
    }
}
