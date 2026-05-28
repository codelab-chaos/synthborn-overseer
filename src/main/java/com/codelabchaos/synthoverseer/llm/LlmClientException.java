package com.codelabchaos.synthoverseer.llm;

/**
 * Runtime exception thrown by {@link LlmClient} implementations when an upstream call fails.
 * Wrap network errors, non-2xx HTTP responses, and malformed payloads — the {@code OsCommand}
 * world-thread handler converts these into a clear chat message to the player.
 *
 * <p>The {@link #getMessage()} value is the full diagnostic for logs (includes truncated
 * response body for malformed-payload cases). For player-facing surfaces use
 * {@link #userMessage(Throwable)} which returns a short clean one-liner — never raw JSON.
 */
public class LlmClientException extends RuntimeException {

    /** Hard cap on the user-facing message length — chat messages don't need essays. */
    private static final int USER_MESSAGE_LIMIT = 160;

    public LlmClientException(String message) {
        super(message);
    }

    public LlmClientException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * Player-friendly one-liner for this exception. Subclasses override to provide a
     * specific phrasing; the default strips noise from {@link #getMessage()}.
     */
    public String userMessage() {
        return clean(getMessage());
    }

    /**
     * Static entry point used by command/UI callers — handles arbitrary {@link Throwable}s
     * (timeouts, IO failures, anything caught generically) without forcing every site to
     * unwrap and instanceof-check.
     */
    public static String userMessage(Throwable t) {
        if (t == null) return "unknown error";
        if (t instanceof LlmClientException lce) return lce.userMessage();
        String simpleName = t.getClass().getSimpleName();
        String msg = t.getMessage();
        if (msg == null || msg.isBlank()) return simpleName;
        return clean(simpleName + ": " + msg);
    }

    /** Strip newlines + collapse whitespace + truncate, so a chat/bubble line stays one row. */
    private static String clean(String raw) {
        if (raw == null || raw.isBlank()) return "unknown error";
        String oneLine = raw.replaceAll("\\s+", " ").trim();
        if (oneLine.length() <= USER_MESSAGE_LIMIT) return oneLine;
        return oneLine.substring(0, USER_MESSAGE_LIMIT) + "…";
    }
}
