package com.codelabchaos.synthoverseer.llm;

import javax.annotation.Nonnull;

/**
 * Abstraction over an OpenAI-compatible chat completion endpoint. Implementations:
 * <ul>
 *   <li>{@link StubLlmClient} — default when configuration is incomplete; returns a canned
 *       "stub mode" reply so the rest of the plumbing is testable without a real provider.</li>
 *   <li>{@code OpenAiClient} (Story 1.1) — HTTP-backed, talks to LM Studio / OpenRouter / etc.</li>
 * </ul>
 *
 * <p>Calls are synchronous and may block; the plugin is responsible for invoking them off the
 * world thread via the {@code Overseer-LLM} executor. See {@code design.md} threading section.
 */
public interface LlmClient {
    /**
     * Submit a chat request and wait for the response.
     *
     * @throws LlmClientException on any transport, protocol, or parsing failure.
     */
    @Nonnull
    ChatResponse chat(@Nonnull ChatRequest request);
}
