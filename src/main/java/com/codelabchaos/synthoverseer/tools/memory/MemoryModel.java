package com.codelabchaos.synthoverseer.tools.memory;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Locale;

/**
 * Value objects shared by the memory subsystem. Kept in one file because each is a small
 * record/enum and they're only meaningful together.
 *
 * <h2>Slug normalisation</h2>
 *
 * Slugs are the persistent identity of a memory and become the filename on disk
 * ({@code <slug>.md}). The LLM may pass any form ("Prefers Tudor Builds!", "main base coords",
 * "EldermillVillage"); we normalise to lowercase-hyphenated alphanumerics so the filesystem
 * stays predictable and recall calls are robust to capitalisation drift across turns.
 *
 * <h2>Why a sealed type taxonomy</h2>
 *
 * The LLM benefits from a finite set of memory types — it can group, filter, and reason about
 * "what kinds of things do I remember?" without having to guess naming conventions. Six v1
 * categories cover the use cases identified during the M6 side-quest:
 * {@code preference}, {@code location}, {@code project} (per-player by default);
 * {@code feedback} (world by default — "the Overseer learns from corrections across players");
 * {@code reference} + {@code note} (either scope).
 */
public final class MemoryModel {

    private MemoryModel() {}

    public enum MemoryType {
        PREFERENCE, LOCATION, PROJECT, FEEDBACK, REFERENCE, NOTE;

        @Nonnull
        public String token() {
            return name().toLowerCase(Locale.ROOT);
        }

        @Nullable
        public static MemoryType fromToken(@Nullable String token) {
            if (token == null) return null;
            String key = token.trim().toUpperCase(Locale.ROOT);
            for (MemoryType t : values()) {
                if (t.name().equals(key)) return t;
            }
            return null;
        }

        /** Default scope for this type when the caller doesn't pass one explicitly. */
        @Nonnull
        public MemoryScope defaultScope() {
            return this == FEEDBACK ? MemoryScope.WORLD : MemoryScope.PLAYER;
        }
    }

    public enum MemoryScope {
        PLAYER, WORLD;

        @Nonnull
        public String token() {
            return name().toLowerCase(Locale.ROOT);
        }

        @Nullable
        public static MemoryScope fromToken(@Nullable String token) {
            if (token == null) return null;
            String key = token.trim().toUpperCase(Locale.ROOT);
            for (MemoryScope s : values()) {
                if (s.name().equals(key)) return s;
            }
            return null;
        }
    }

    /**
     * A single memory: the unique slug, a human description used in the always-on context
     * segment, the typed category, the scope (player/world), an ISO-8601 created date for
     * the frontmatter, and the markdown body.
     */
    public record MemoryEntry(
            @Nonnull String slug,
            @Nonnull String description,
            @Nonnull MemoryType type,
            @Nonnull MemoryScope scope,
            @Nonnull String createdIso,
            @Nonnull String body) {}

    /**
     * Normalise an LLM-supplied identifier to a filesystem-safe slug: lowercase alphanumerics
     * + hyphens, capped at {@link #MAX_SLUG_LENGTH} chars. Returns null if the input has no
     * alphanumeric content at all (caller should treat as invalid and surface a structured
     * error to the LLM).
     */
    public static final int MAX_SLUG_LENGTH = 64;

    @Nullable
    public static String normaliseSlug(@Nullable String raw) {
        if (raw == null) return null;
        StringBuilder b = new StringBuilder(raw.length());
        boolean lastWasHyphen = true;
        boolean lastWasLower = false;
        for (int i = 0; i < raw.length(); i++) {
            char in = raw.charAt(i);
            boolean isUpper = in >= 'A' && in <= 'Z';
            boolean isLower = in >= 'a' && in <= 'z';
            boolean isDigit = in >= '0' && in <= '9';
            if (isUpper || isLower || isDigit) {
                // CamelCase boundary: insert a hyphen before an uppercase letter that
                // follows a lowercase or digit. So "EldermillVillage" → "eldermill-village".
                if (isUpper && lastWasLower && !lastWasHyphen && b.length() > 0) {
                    b.append('-');
                }
                b.append(isUpper ? (char) (in + 32) : in);
                lastWasHyphen = false;
                lastWasLower = isLower || isDigit;
            } else if (!lastWasHyphen && b.length() > 0) {
                b.append('-');
                lastWasHyphen = true;
                lastWasLower = false;
            }
            if (b.length() >= MAX_SLUG_LENGTH) break;
        }
        while (b.length() > 0 && b.charAt(b.length() - 1) == '-') {
            b.setLength(b.length() - 1);
        }
        return b.length() == 0 ? null : b.toString();
    }
}
