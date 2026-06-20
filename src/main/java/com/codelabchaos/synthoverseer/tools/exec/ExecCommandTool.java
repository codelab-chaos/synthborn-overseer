package com.codelabchaos.synthoverseer.tools.exec;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.command.system.CommandManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Dispatch an in-game console command through the current in-game Overseer caller's
 * {@link PlayerRef}. Last-resort tool: prefer dedicated tools ({@code place_blocks},
 * {@code query_surroundings}, NPC tools) when they cover the action.
 *
 * <h2>Safety model</h2>
 *
 * <ul>
 *   <li>Current implementation: the sender is the in-game caller's {@link PlayerRef}.
 *       Hytale's per-command permission checks ({@code AbstractCommand.hasPermission(sender)})
 *       apply. Headless/RCON autonomy needs a separate sender model.</li>
 *   <li>A {@link CommandDenylist} head-word check refuses entries listed in
 *       {@code overseer.exec.denylist}. Default-allow when the denylist is empty.</li>
 *   <li>Audit log every call: {@code [exec_command] by=<player> cmd=<line> result=<ok|denied|error>}.</li>
 *   <li>Async by nature: {@code CommandManager.handleCommand} returns a
 *       {@link CompletableFuture}. We await with a bounded timeout and return a structured
 *       JSON the LLM can read.</li>
 * </ul>
 *
 * <h2>Output shape</h2>
 *
 * <pre>{@code
 * { "ok": true,  "command": "synth list" }
 * { "ok": false, "command": "op Player", "error": "denied by denylist" }
 * { "ok": false, "command": "weather rain", "error": "dispatch failed: <message>" }
 * }</pre>
 *
 * The actual game-side response (the command's chat output) reaches the player normally via
 * the sender's {@code IMessageReceiver} interface — the LLM doesn't need to relay it.
 */
public final class ExecCommandTool implements Tool {

    private static final Logger LOG = Logger.getLogger(ExecCommandTool.class.getName());

    public static final String NAME = "exec_command";

    // Some commands (notably /undo on large BlockSelection.place results) take >10s to
    // complete. Live test on 2026-05-28: undo of a 7x7x7 prefab placement clocked at ~10s
    // and our 10s budget reported "await failed" while BuilderTools logged success in
    // parallel — the LLM saw a phantom failure and went hunting for clearblocks/delete
    // commands. Bumped to 30s so write-ish commands resolve before we give up.
    private static final long DISPATCH_TIMEOUT_MS = 30_000L;
    private static final long WORLD_HOP_TIMEOUT_MS = 32_000L;
    private static final String DESCRIPTION =
            "Execute an in-game console command through the current in-game Overseer caller's "
                    + "PlayerRef. Current implementation is player-bound; headless/RCON autonomy "
                    + "needs a separate sender model. The player's permissions still apply. "
                    + "Use this only when no dedicated tool covers the action; "
                    + "prefer place_blocks, query_surroundings, npc_details, etc. when they "
                    + "fit. Call list_commands first if you're unsure what's available. "
                    + "Commands matching exec.protected-heads are hidden/refused because they "
                    + "have direct tools or can recurse/stall when run through this bridge. "
                    + "Command should be the bare command line (e.g. \"synth list\" or "
                    + "\"weather rain\"), not prefixed with /.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"command\":{\"type\":\"string\",\"description\":\"Full command line, "
                    + "without leading slash. Example: \\\"synth list\\\", \\\"weather rain\\\".\"}"
                    + "},"
                    + "\"required\":[\"command\"]}";

    private final CommandDenylist denylist;
    private final ExecCommandPolicy policy;

    public ExecCommandTool(@Nonnull CommandDenylist denylist) {
        this(denylist, ExecCommandPolicy.DEFAULT);
    }

    public ExecCommandTool(@Nonnull CommandDenylist denylist, @Nonnull ExecCommandPolicy policy) {
        this.denylist = denylist;
        this.policy = policy;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        // Fulladmin is default-on: the tool may dispatch any console command the current
        // in-game caller has permission to run, subject to the configured head-word denylist.
        return config.isToolEnabled(NAME, true);
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        Object rawCmd = args.get("command");
        if (!(rawCmd instanceof String) || ((String) rawCmd).isBlank()) {
            return "{\"error\":\"missing or empty 'command' argument\"}";
        }
        String commandLine = ((String) rawCmd).trim();
        // Strip a leading slash if the LLM added one (the docs say not to, but be tolerant).
        String normalized = commandLine.startsWith("/") ? commandLine.substring(1).trim() : commandLine;
        if (normalized.isEmpty()) {
            return "{\"error\":\"command line is empty after normalising\"}";
        }

        if (policy.isProtectedCommand(normalized)) {
            String head = CommandDenylist.headOf(normalized);
            LOG.warning("[exec_command] protected head=" + head + " cmd=" + normalized
                    + " policy=" + policy.protectedHeadPatterns());
            return "{\"ok\":false,\"command\":\"" + escape(normalized)
                    + "\",\"error\":\"protected command: use the dedicated SynthOverseer/placement tool instead of exec_command\"}";
        }

        if (denylist.isDenied(normalized)) {
            String head = CommandDenylist.headOf(normalized);
            LOG.warning("[exec_command] denied head=" + head + " cmd=" + normalized);
            return "{\"ok\":false,\"command\":\"" + escape(normalized)
                    + "\",\"error\":\"denied by denylist (head='" + escape(head) + "')\"}";
        }

        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return "{\"error\":\"no player context — exec_command requires an in-game caller\"}";
        }

        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                result.complete(dispatchOnWorldThread(playerEntity, context, normalized));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[exec_command] world-hop failed", t);
            return "{\"ok\":false,\"command\":\"" + escape(normalized)
                    + "\",\"error\":\"world-thread hop failed: " + escape(String.valueOf(t.getMessage())) + "\"}";
        }
    }

    @Nonnull
    private String dispatchOnWorldThread(@Nonnull Ref<EntityStore> playerEntity,
                                         @Nonnull ToolCallContext context,
                                         @Nonnull String commandLine) {
        PlayerRef sender = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
        if (sender == null) {
            return "{\"ok\":false,\"command\":\"" + escape(commandLine)
                    + "\",\"error\":\"caller has no PlayerRef component\"}";
        }
        String who = safeUsername(sender);

        CompletableFuture<Void> dispatch;
        try {
            dispatch = CommandManager.get().handleCommand(sender, commandLine);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[exec_command] by=" + who + " cmd=" + commandLine + " dispatch threw", t);
            return "{\"ok\":false,\"command\":\"" + escape(commandLine)
                    + "\",\"error\":\"dispatch threw: " + escape(String.valueOf(t.getMessage())) + "\"}";
        }
        if (dispatch == null) {
            LOG.warning("[exec_command] by=" + who + " cmd=" + commandLine + " dispatch returned null");
            return "{\"ok\":false,\"command\":\"" + escape(commandLine) + "\",\"error\":\"dispatch returned null\"}";
        }

        try {
            dispatch.get(DISPATCH_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[exec_command] by=" + who + " cmd=" + commandLine + " await failed", t);
            return "{\"ok\":false,\"command\":\"" + escape(commandLine)
                    + "\",\"error\":\"await failed: " + escape(String.valueOf(t.getMessage())) + "\"}";
        }
        LOG.info("[exec_command] by=" + who + " cmd=" + commandLine + " result=ok");
        return "{\"ok\":true,\"command\":\"" + escape(commandLine) + "\"}";
    }

    public static boolean isProtectedCommand(@Nonnull String commandLine) {
        return ExecCommandPolicy.DEFAULT.isProtectedCommand(commandLine);
    }

    @Nonnull
    private static String safeUsername(@Nonnull PlayerRef pr) {
        try { return pr.getUsername(); } catch (Throwable t) { return "<unknown>"; }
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
