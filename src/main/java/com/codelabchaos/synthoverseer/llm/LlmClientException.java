package com.codelabchaos.synthoverseer.llm;

/**
 * Runtime exception thrown by {@link LlmClient} implementations when an upstream call fails.
 * Wrap network errors, non-2xx HTTP responses, and malformed payloads — the {@code OsCommand}
 * world-thread handler converts these into a clear chat message to the player.
 */
public class LlmClientException extends RuntimeException {
    public LlmClientException(String message) {
        super(message);
    }

    public LlmClientException(String message, Throwable cause) {
        super(message, cause);
    }
}
