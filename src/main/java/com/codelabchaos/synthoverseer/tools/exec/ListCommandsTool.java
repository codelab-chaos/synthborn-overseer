package com.codelabchaos.synthoverseer.tools.exec;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.commands.CustomCommandUsage;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.command.system.AbstractCommand;
import com.hypixel.hytale.server.core.command.system.CommandManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Read-only catalog of console commands the current in-game Overseer caller can run. The LLM
 * uses this to discover what's available before calling {@link ExecCommandTool}.
 *
 * <p>Result shape:
 * <pre>{@code
 * {
 *   "total": 47,
 *   "shown": 170,
 *   "filter": "synth",                  // null when none supplied
 *   "commands": [
 *     { "name": "synth", "usage": "/synth <subcommand>" },
 *     ...
 *   ]
 * }
 * }</pre>
 *
 * <p>{@code usage} is whatever {@code AbstractCommand.getUsageShort(sender, false)} returns —
 * Hytale's own built-in usage doc, filtered to the in-game caller's permissions.
 *
 * <p>The list is filtered through the caller's actual permissions via
 * {@code AbstractCommand.hasPermission(sender)} — commands the player can't run aren't
 * advertised. That keeps the LLM's affordance honest: it sees only what the human caller
 * could type themselves.
 */
public final class ListCommandsTool implements Tool {

    private static final Logger LOG = Logger.getLogger(ListCommandsTool.class.getName());

    public static final String NAME = "list_commands";

    private static final int DEFAULT_LIMIT = 200;
    private static final int HARD_MAX_LIMIT = 500;
    private static final long WORLD_HOP_TIMEOUT_MS = 5_000L;

    private static final String DESCRIPTION =
            "List the in-game console commands the current in-game Overseer caller can run via exec_command. "
                    + "SynthOverseer-owned commands and native undo are intentionally omitted because "
                    + "direct tools cover those flows. Use this when the user asks 'what can I do?', "
                    + "'what commands are available?', or before "
                    + "calling exec_command for a command you're not sure about. Optionally "
                    + "filter by a substring (matches anywhere in the command name). The prompt "
                    + "already includes the full console-commands-primer; this tool is for live checks.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"filter\":{\"type\":\"string\",\"description\":\"Substring to match in "
                    + "command names (case-insensitive). Omit to list all.\"},"
                    + "\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":" + HARD_MAX_LIMIT
                    + ",\"description\":\"Max commands to return (default " + DEFAULT_LIMIT + ").\"}"
                    + "},"
                    + "\"required\":[]}";

    private final ExecCommandPolicy policy;

    public ListCommandsTool() {
        this(ExecCommandPolicy.DEFAULT);
    }

    public ListCommandsTool(@Nonnull ExecCommandPolicy policy) {
        this.policy = policy;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        // Fulladmin is default-on alongside exec_command. The returned list is still filtered
        // through the current in-game caller's Hytale permissions.
        return config.isToolEnabled(NAME, true);
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return "{\"error\":\"no player context — list_commands requires an in-game caller\"}";
        }

        String filter = stringArg(args, "filter");
        int limit = clamp(intArg(args, "limit", DEFAULT_LIMIT), 1, HARD_MAX_LIMIT);

        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                result.complete(listOnWorldThread(playerEntity, context, filter, limit));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[list_commands] world-hop failed", t);
            return "{\"error\":\"world-thread hop failed: " + escape(String.valueOf(t.getMessage())) + "\"}";
        }
    }

    @Nonnull
    private String listOnWorldThread(@Nonnull Ref<EntityStore> playerEntity,
                                     @Nonnull ToolCallContext context,
                                     String filter,
                                     int limit) {
        PlayerRef sender = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
        if (sender == null) {
            return "{\"error\":\"caller has no PlayerRef component\"}";
        }

        Map<String, AbstractCommand> registry;
        try {
            registry = CommandManager.get().getCommandRegistration();
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[list_commands] CommandManager.get() failed", t);
            return "{\"error\":\"CommandManager unavailable\"}";
        }
        if (registry == null || registry.isEmpty()) {
            return "{\"total\":0,\"shown\":0,\"commands\":[]}";
        }

        String filterLower = (filter == null || filter.isBlank()) ? null : filter.trim().toLowerCase();

        // Sort by name for stable LLM-readable output.
        TreeMap<String, AbstractCommand> sorted = new TreeMap<>(registry);

        int totalVisible = 0;
        List<String[]> rows = new ArrayList<>();   // [name, usageShort]
        for (Map.Entry<String, AbstractCommand> entry : sorted.entrySet()) {
            String name = entry.getKey();
            AbstractCommand cmd = entry.getValue();
            if (cmd == null || name == null || name.isBlank()) continue;
            if (policy.isProtectedCommand(name)) continue;

            // Filter by player permission first; if they can't run it, hide it.
            boolean canSee;
            try { canSee = cmd.hasPermission(sender); }
            catch (Throwable t) { canSee = true; }
            if (!canSee) continue;

            totalVisible++;
            if (filterLower != null && !name.toLowerCase().contains(filterLower)) continue;
            if (rows.size() >= limit) continue;

            String usage;
            try {
                usage = String.valueOf(cmd.getUsageShort(sender, false));
            } catch (Throwable t) {
                usage = "(usage unavailable)";
            }
            String customUsage = CustomCommandUsage.usageFor(name);
            if (customUsage != null) usage = customUsage;
            rows.add(new String[]{name, usage});
        }

        StringBuilder b = new StringBuilder(256 + rows.size() * 80);
        b.append('{');
        b.append("\"total\":").append(totalVisible).append(',');
        b.append("\"shown\":").append(rows.size()).append(',');
        b.append("\"filter\":");
        if (filterLower == null) b.append("null");
        else b.append('"').append(escape(filterLower)).append('"');
        b.append(',');
        b.append("\"commands\":[");
        for (int j = 0; j < rows.size(); j++) {
            if (j > 0) b.append(',');
            String[] row = rows.get(j);
            b.append("{\"name\":\"").append(escape(row[0])).append('"');
            b.append(",\"usage\":\"").append(escape(row[1])).append("\"}");
        }
        b.append("]}");
        return b.toString();
    }

    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        return v instanceof String s ? s : null;
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(v, hi));
    }

    @Nonnull
    private static String escape(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n', '\r' -> out.append(' ');
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
