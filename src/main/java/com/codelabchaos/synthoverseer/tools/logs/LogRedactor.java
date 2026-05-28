package com.codelabchaos.synthoverseer.tools.logs;

import javax.annotation.Nonnull;
import java.util.regex.Pattern;

/**
 * Defensive redaction layer for any log content the Overseer might surface to an LLM.
 * Strips secrets that frequently appear in Hytale server logs:
 *
 * <ul>
 *   <li>{@code Bearer <token>} auth headers (Hytale identity / session tokens).</li>
 *   <li>OpenAI / OpenRouter style API keys ({@code sk-...}).</li>
 *   <li>JWT body fragments ({@code iat=}, {@code exp=}, {@code cnf=}, etc.).</li>
 *   <li>UUIDs (overshare-leaning; we don't NEED them in LLM context for diagnostics).</li>
 * </ul>
 *
 * <p>The redactor is intentionally aggressive — false positives are easier to recover from
 * (LLM gets {@code <REDACTED>} where it would have seen a token) than false negatives
 * (token leaks into the LLM's context, then potentially into a remote model's logs).
 *
 * <p>Safe to call on every line. Patterns are pre-compiled once and shared across calls.
 */
public final class LogRedactor {

    private static final Pattern BEARER = Pattern.compile(
            "Bearer\\s+[A-Za-z0-9\\-_\\.=]{8,}", Pattern.CASE_INSENSITIVE);
    private static final Pattern API_KEY = Pattern.compile(
            "\\bsk-[A-Za-z0-9\\-_]{16,}\\b");
    private static final Pattern AUTH_LINE = Pattern.compile(
            "(auth(?:orization)?=)([^,\\s)\"]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern JWT_TOKEN = Pattern.compile(
            "\\beyJ[A-Za-z0-9\\-_]+\\.[A-Za-z0-9\\-_]+\\.[A-Za-z0-9\\-_]+\\b");
    private static final Pattern JWT_FIELDS = Pattern.compile(
            "\\b(iat|exp|nbf|cnf|sub|aud|iss|kid)=[^,\\s)]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern UUID = Pattern.compile(
            "\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b",
            Pattern.CASE_INSENSITIVE);

    private LogRedactor() {}

    @Nonnull
    public static String redact(@Nonnull String line) {
        String s = line;
        s = BEARER.matcher(s).replaceAll("Bearer <REDACTED>");
        s = API_KEY.matcher(s).replaceAll("<REDACTED_API_KEY>");
        s = AUTH_LINE.matcher(s).replaceAll("$1<REDACTED>");
        s = JWT_TOKEN.matcher(s).replaceAll("<REDACTED_JWT>");
        s = JWT_FIELDS.matcher(s).replaceAll("$1=<REDACTED>");
        s = UUID.matcher(s).replaceAll("<UUID>");
        return s;
    }
}
