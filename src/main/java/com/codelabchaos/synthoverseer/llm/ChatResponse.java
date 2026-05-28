package com.codelabchaos.synthoverseer.llm;

import com.codelabchaos.synthoverseer.tools.ToolCall;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * OpenAI-compatible chat completion response. Holds just enough to render a player-facing
 * reply and to log provenance.
 *
 * @param content       the assistant's text content (never null; empty allowed for tool-only replies)
 * @param model         the model id echoed back by the provider, when available
 * @param finishReason  upstream finish reason ({@code "stop"}, {@code "length"}, {@code "tool_calls"}…)
 * @param stub          true when this came from {@link StubLlmClient} rather than a real provider
 * @param toolCalls     non-empty when the LLM requested tool calls (finish reason is typically
 *                      {@code "tool_calls"}). {@link com.codelabchaos.synthoverseer.llm.PromptPipeline}
 *                      executes each via {@code ToolRegistry}, appends the results, and re-sends
 *                      the conversation until the model returns a textual reply.
 */
public record ChatResponse(
        @Nonnull String content,
        @Nullable String model,
        @Nullable String finishReason,
        boolean stub,
        @Nonnull List<ToolCall> toolCalls) {

    public ChatResponse {
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(toolCalls, "toolCalls");
        toolCalls = Collections.unmodifiableList(List.copyOf(toolCalls));
    }

    /** Backwards-compatible four-arg constructor: no tool calls attached. */
    public ChatResponse(@Nonnull String content,
                        @Nullable String model,
                        @Nullable String finishReason,
                        boolean stub) {
        this(content, model, finishReason, stub, List.of());
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }

    @Nonnull
    public static ChatResponse stubResponse(@Nonnull String content) {
        return new ChatResponse(content, "stub", "stub", true);
    }
}
