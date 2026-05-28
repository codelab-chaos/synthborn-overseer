package com.codelabchaos.synthoverseer.tools.exec;

import com.codelabchaos.synthoverseer.config.OverseerConfig;

import javax.annotation.Nonnull;
import java.util.Set;
import java.util.TreeSet;

/**
 * Default-allow denylist for the {@code exec_command} tool. Matches on the **head word** of
 * the command line (everything before the first whitespace) — so denying {@code "op"} blocks
 * {@code "op SomePlayer"}; denying {@code "synth"} blocks every {@code synth ...} subcommand.
 *
 * <p>Empty denylist = no restriction; the LLM may dispatch any command the calling player's
 * own permissions allow. The SDK's own per-command permission checks
 * ({@code AbstractCommand.hasPermission(sender)}) still apply on top, so the LLM cannot
 * escalate beyond the human caller — but commands that ARE within the player's permissions
 * (e.g. {@code op} for an op-level player) need an explicit denylist entry if you want them
 * blocked.
 *
 * <p>Loaded once at plugin {@code setup()}. Sources, in order:
 * <ol>
 *   <li>{@code overseer-config.json}'s {@code exec.denylist} array.</li>
 *   <li>System property {@code overseer.exec.denylist} (comma-separated).</li>
 *   <li>Env var {@code OVERSEER_EXEC_DENYLIST} (comma-separated).</li>
 * </ol>
 * Entries are lower-cased on load; the head-word check is case-insensitive.
 *
 * <h2>Suggested starter denylist</h2>
 *
 * Commands that are catastrophic if the LLM hallucinates them — even when the player IS an
 * op and the SDK wouldn't otherwise block them:
 * <pre>
 *   ["op", "deop", "stop", "kick", "ban", "unban", "save-all", "save-stop"]
 * </pre>
 * Keep this small and intentional. Wider denials should usually live in Hytale's own
 * permission system, not here.
 */
public final class CommandDenylist {

    private final Set<String> denied;

    public CommandDenylist(@Nonnull Set<String> denied) {
        this.denied = Set.copyOf(denied);
    }

    @Nonnull
    public static CommandDenylist fromConfig(@Nonnull OverseerConfig config) {
        return new CommandDenylist(new TreeSet<>(config.execDenylist()));
    }

    /** True if the given command line's head word is denied. */
    public boolean isDenied(@Nonnull String commandLine) {
        return denied.contains(headOf(commandLine));
    }

    @Nonnull
    public Set<String> heads() {
        return denied;
    }

    public boolean isEmpty() {
        return denied.isEmpty();
    }

    /** Extract the head word (lowercased, leading "/" stripped) of a command line. */
    @Nonnull
    public static String headOf(@Nonnull String commandLine) {
        String s = commandLine.trim();
        if (s.startsWith("/")) s = s.substring(1).trim();
        int sp = indexOfWhitespace(s);
        String head = (sp < 0) ? s : s.substring(0, sp);
        return head.toLowerCase();
    }

    private static int indexOfWhitespace(@Nonnull String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) return i;
        }
        return -1;
    }
}
