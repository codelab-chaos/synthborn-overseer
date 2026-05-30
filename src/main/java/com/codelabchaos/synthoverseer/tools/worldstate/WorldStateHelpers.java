package com.codelabchaos.synthoverseer.tools.worldstate;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Shared formatting helpers for the world-state-verbs tools (time / weather / teleport /
 * map markers / stats / etc.). Tools all emit the same {@code {"ok":true|false, ...}}
 * JSON envelope so the LLM only has to learn one response shape across the whole batch.
 */
public final class WorldStateHelpers {

    private WorldStateHelpers() {}

    @Nonnull
    public static String error(@Nonnull String message) {
        return "{\"ok\":false,\"error\":\"" + escape(message) + "\"}";
    }

    @Nonnull
    public static String escape(@Nullable String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append(' ');
                case '\r' -> out.append(' ');
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /** Map a 0..1 day-progress to a coarse phase label the LLM can reason about. */
    @Nonnull
    public static String dayPhase(double progress) {
        // Hytale's day cycle: 0.0 = midnight, 0.25 = sunrise, 0.5 = noon, 0.75 = sunset.
        if (progress < 0.20) return "night";
        if (progress < 0.30) return "sunrise";
        if (progress < 0.45) return "morning";
        if (progress < 0.55) return "noon";
        if (progress < 0.70) return "afternoon";
        if (progress < 0.80) return "sunset";
        return "night";
    }

    /** Map an LLM-friendly phase name back to a canonical day-progress (0..1). */
    public static double phaseToDayProgress(@Nonnull String phase) {
        return switch (phase.trim().toLowerCase()) {
            case "midnight" -> 0.0;
            case "night" -> 0.05;
            case "sunrise", "dawn" -> 0.25;
            case "morning" -> 0.35;
            case "noon", "midday" -> 0.5;
            case "afternoon" -> 0.6;
            case "sunset", "dusk" -> 0.75;
            case "evening" -> 0.78;
            default -> -1.0;
        };
    }
}
