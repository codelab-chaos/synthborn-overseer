package com.codelabchaos.synthoverseer.tools.exec;

import com.codelabchaos.synthoverseer.config.OverseerConfig;

import javax.annotation.Nonnull;
import java.util.List;

/**
 * Shared visibility/execution policy for the raw {@code exec_command} bridge.
 *
 * <p>Patterns match command head-words. Exact entries match one head ({@code undo}); entries
 * ending in {@code *} match by prefix ({@code os-*} hides {@code os-village}).
 */
public final class ExecCommandPolicy {

    public static final ExecCommandPolicy DEFAULT =
            new ExecCommandPolicy(OverseerConfig.DEFAULT_EXEC_PROTECTED_HEADS);

    private final List<String> protectedHeadPatterns;

    public ExecCommandPolicy(@Nonnull List<String> protectedHeadPatterns) {
        this.protectedHeadPatterns = List.copyOf(normalized(protectedHeadPatterns));
    }

    @Nonnull
    public static ExecCommandPolicy fromConfig(@Nonnull OverseerConfig config) {
        return new ExecCommandPolicy(config.execProtectedHeads());
    }

    @Nonnull
    public List<String> protectedHeadPatterns() {
        return protectedHeadPatterns;
    }

    public boolean isProtectedCommand(@Nonnull String commandLine) {
        String head = CommandDenylist.headOf(commandLine);
        for (String pattern : protectedHeadPatterns) {
            if (matches(pattern, head)) return true;
        }
        return false;
    }

    private static boolean matches(@Nonnull String pattern, @Nonnull String head) {
        if (pattern.endsWith("*")) {
            String prefix = pattern.substring(0, pattern.length() - 1);
            return head.startsWith(prefix);
        }
        return head.equals(pattern);
    }

    @Nonnull
    private static List<String> normalized(@Nonnull List<String> input) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>(input.size());
        for (String item : input) {
            if (item == null) continue;
            String t = item.trim().toLowerCase();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }
}
