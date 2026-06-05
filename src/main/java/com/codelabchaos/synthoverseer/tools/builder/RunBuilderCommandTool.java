package com.codelabchaos.synthoverseer.tools.builder;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.builder.BuilderCommandsCatalog.Command;
import com.codelabchaos.synthoverseer.tools.builder.BuilderCommandsCatalog.Param;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.command.system.CommandManager;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@code run_builder_command} — dispatch any catalog-known Hytale BuilderTools command on
 * behalf of the calling player.
 *
 * <p>The LLM picks a command name (validated against {@link BuilderCommandsCatalog}), supplies
 * the typed args, and this tool formats them into a command line that {@code CommandManager}
 * hands off to Hytale exactly as if the player had typed it. Hytale's own BuilderTools undo
 * stack covers the write, so {@code /undo} and {@code /osu} revert correctly.
 *
 * <h2>What this DOESN'T do</h2>
 *
 * <ul>
 *   <li>Validate the player's permissions — Hytale's {@code CommandManager} refuses at
 *       dispatch time when the player lacks {@code hytale:WorldEditor}; we surface that as a
 *       structured error.</li>
 *   <li>Resolve block ids against the asset map — Hytale's command parser does that. An
 *       unknown id surfaces as a command-side error.</li>
 *   <li>Capture pre-state for selective undo. Volume operations through BuilderTools join
 *       Hytale's LIFO undo stack; selective revert requires the dedicated
 *       {@code remove_placement} path that stores its own snapshot.</li>
 * </ul>
 *
 * <h2>Why a single dispatcher instead of N typed tools</h2>
 *
 * 17 curated commands × one Tool subclass each = 17 entries in the LLM-facing tool spec, ~5
 * KB of advertisement overhead per prompt. One dispatcher with a {@code name} parameter
 * collapses that to a single tool ad — the LLM browses the catalog via
 * {@code list_builder_commands} when it needs to know what's available, then dispatches.
 */
public final class RunBuilderCommandTool implements Tool {

    private static final Logger LOG = Logger.getLogger(RunBuilderCommandTool.class.getName());

    public static final String NAME = "run_builder_command";

    private static final long DISPATCH_TIMEOUT_MS = 15_000L;

    /**
     * Catalog command names that actually write blocks to the world (the BuilderTools volume
     * edits). Only these are journaled as placements — non-mutating verbs (selection, history,
     * warp, weather, give, stats, copy-to-clipboard) must NOT pollute the recent-placements
     * segment. Entries are non-restorable: BuilderTools owns the writes, so revert is LIFO via
     * Hytale's {@code /undo} only, not selective {@code remove_placement}.
     */
    private static final Set<String> WORLD_MUTATING = Set.of(
            "block set", "block setstate", "block setticking", "block row", "block bulk replace",
            "set", "fillblocks", "clearblocks", "replace", "hollow", "walls", "clearentities",
            "repairfillers", "cut", "paste", "move", "flip", "rotate", "wall", "stack");

    private static final String DESCRIPTION =
            "Dispatch a catalog-known Hytale console command on behalf of the calling player. "
                    + "Coverage spans (1) BuilderTools — fillblocks / clearblocks / replace / "
                    + "copy / cut / paste / move / flip / rotate / hollow / stack / wall / "
                    + "pos1 / pos2 / undo / redo / deselect (volume edits join Hytale's undo "
                    + "stack so /undo or /osu reverts), AND (2) world-state verbs — warp go|"
                    + "set|list|remove, weather set|get|reset, gamemode, give, heal, kill, "
                    + "whereami, sleep, spawn, inventory clear|backpack|see, player stats "
                    + "get|set|settomax|add|reset|dump, player effect apply|clear, sound 2d|3d. "
                    + "The catalog also includes native /block commands and broader BuilderTools "
                    + "selection, clipboard, transform, history, and volume edit commands. "
                    + "Call list_builder_commands first to discover args + permission group for "
                    + "a specific command. Required permission varies (hytale:WorldEditor / "
                    + "hytale:Builder / hytale:Adventurer / anyone) — surfaced per-command in "
                    + "the catalog. Hytale's CommandManager refuses if the player lacks the "
                    + "matching group and we return that as a structured error.";

    private final BuilderCommandsCatalog catalog;
    private final PlacementJournal journal;

    public RunBuilderCommandTool(@Nonnull BuilderCommandsCatalog catalog, @Nonnull PlacementJournal journal) {
        this.catalog = catalog;
        this.journal = journal;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }

    @Override
    @Nonnull
    public String parameterSchemaJson() {
        // Build the enum of allowed names from the catalog so the LLM only sees commands
        // we actually support. Args is a free-form object whose contents depend on which
        // command is selected — schema validation is per-command, done in execute().
        StringBuilder b = new StringBuilder(512);
        b.append("{\"type\":\"object\",\"properties\":{");
        b.append("\"name\":{\"type\":\"string\",\"enum\":[");
        boolean first = true;
        for (Command c : catalog.all()) {
            if (!first) b.append(',');
            first = false;
            b.append('"').append(c.name()).append('"');
        }
        b.append("],\"description\":\"Catalog command to dispatch. Use list_builder_commands "
                + "to see args for each.\"},");
        b.append("\"args\":{\"type\":\"object\",\"description\":\"Args dict for the chosen "
                + "command. Key names + types must match the command's params (see "
                + "list_builder_commands). Pass an empty object {} for commands with no args.\"}");
        b.append("},\"required\":[\"name\",\"args\"]}");
        return b.toString();
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        Object nameObj = args.get("name");
        if (!(nameObj instanceof String cmdName) || cmdName.isBlank()) {
            return error("missing or empty 'name'");
        }
        Command cmd = catalog.find(cmdName);
        if (cmd == null) {
            return error("unknown command '" + cmdName + "' — call list_builder_commands "
                    + "for the catalog");
        }

        Object argsObj = args.get("args");
        if (!(argsObj instanceof Map<?, ?> argsMap)) {
            return error("missing 'args' object (pass {} for no-arg commands)");
        }

        // Format the command line from the catalog params. Required params must be present;
        // optional params are appended only when supplied.
        List<String> tokens = new ArrayList<>(cmd.params().size() + 1);
        tokens.add(cmd.name());
        for (Param p : cmd.params()) {
            Object raw = argsMap.get(p.name());
            if (raw == null) {
                if (p.required()) {
                    return error("missing required arg '" + p.name() + "' for command '"
                            + cmd.name() + "'");
                }
                continue;
            }
            String formatted = formatParam(raw, p);
            if (formatted == null) {
                return error("arg '" + p.name() + "' could not be formatted as " + p.type());
            }
            tokens.add(formatted);
        }
        String commandLine = String.join(" ", tokens);

        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return error("no player context — run_builder_command requires an in-game caller");
        }

        // Resolve the PlayerRef to use as the dispatch sender, and grab the player's position
        // in the same hop so a journaled builder edit has a sensible origin (the edit acts on
        // the player's selection, whose region we don't track here). Must happen on the world
        // thread; we hop, hand off, and join. pos[] writes happen-before the future completes.
        final int[] pos = new int[3];
        CompletableFuture<PlayerRef> playerFuture = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                PlayerRef pr = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
                TransformComponent tc = context.store().getComponent(playerEntity, TransformComponent.getComponentType());
                if (tc != null) {
                    var p = tc.getPosition();
                    pos[0] = (int) Math.floor(p.x);
                    pos[1] = (int) Math.floor(p.y);
                    pos[2] = (int) Math.floor(p.z);
                }
                playerFuture.complete(pr);
            } catch (Throwable t) {
                playerFuture.completeExceptionally(t);
            }
        });

        PlayerRef sender;
        try {
            sender = playerFuture.get(DISPATCH_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            return error("failed to resolve PlayerRef: " + String.valueOf(t.getMessage()));
        }
        if (sender == null) {
            return error("player has no PlayerRef component");
        }

        LOG.info("[run_builder_command] by=" + safeUsername(sender) + " dispatching: "
                + commandLine);

        CompletableFuture<Void> dispatch;
        try {
            dispatch = CommandManager.get().handleCommand(sender, commandLine);
        } catch (Throwable t) {
            return error("dispatch threw: " + String.valueOf(t.getMessage()));
        }
        try {
            dispatch.orTimeout(DISPATCH_TIMEOUT_MS, TimeUnit.MILLISECONDS).join();
        } catch (java.util.concurrent.CompletionException ce) {
            Throwable cause = ce.getCause() != null ? ce.getCause() : ce;
            LOG.log(Level.WARNING, "[run_builder_command] dispatch failed", cause);
            return error("command failed: " + String.valueOf(cause.getMessage()));
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[run_builder_command] dispatch awaiting failed", t);
            return error("dispatch await failed: " + String.valueOf(t.getMessage()));
        }

        // Journal world-mutating builder edits so they show up in recent-placements /
        // list_placements and the Overseer knows it ran them. Non-restorable: BuilderTools owns
        // the write, revert is LIFO via /undo. Non-mutating verbs are deliberately not recorded.
        long journalId = 0L;
        if (WORLD_MUTATING.contains(cmd.name())) {
            try {
                UUID uuid = sender.getUuid();
                if (uuid != null) {
                    journalId = journal.append(uuid, "builder", commandLine,
                            pos[0], pos[1], pos[2], null,
                            pos[0], pos[1], pos[2], 0, 0, 0, null);
                }
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[run_builder_command] journal append failed (non-fatal)", t);
            }
        }

        StringBuilder ok = new StringBuilder(96);
        ok.append("{\"ok\":true,\"command\":\"").append(escape(commandLine)).append('"');
        if (journalId > 0) ok.append(",\"journal_id\":").append(journalId);
        ok.append('}');
        return ok.toString();
    }

    @Override
    public boolean enabled(@Nonnull com.codelabchaos.synthoverseer.config.OverseerConfig config) {
        // Default-deny posture as a safety speed bump — the dispatcher can fire any catalog
        // command and they all touch the world. Enable explicitly via config when ready to
        // turn the LLM loose on the builder surface.
        return config.isToolEnabled(NAME, false);
    }

    private static String formatParam(@Nonnull Object raw, @Nonnull Param p) {
        switch (p.type()) {
            case "integer":
                if (raw instanceof Number n) return String.valueOf(n.longValue());
                if (raw instanceof String s) {
                    try { return String.valueOf(Long.parseLong(s.trim())); } catch (NumberFormatException ignored) {}
                }
                return null;
            case "string":
                return raw instanceof String s ? s.trim() : raw.toString();
            case "number":
                if (raw instanceof Number n) return String.valueOf(n.doubleValue());
                if (raw instanceof String s) {
                    try { return String.valueOf(Double.parseDouble(s.trim())); } catch (NumberFormatException ignored) {}
                }
                return null;
            case "boolean":
                if (raw instanceof Boolean b) return Boolean.toString(b);
                return raw.toString();
            default:
                return raw.toString();
        }
    }

    @Nonnull
    private static String safeUsername(@Nonnull PlayerRef pr) {
        try { return pr.getUsername(); } catch (Throwable t) { return "<unknown>"; }
    }

    @Nonnull
    private static String error(@Nonnull String message) {
        return "{\"ok\":false,\"error\":\"" + escape(message) + "\"}";
    }

    @Nonnull
    private static String escape(@Nonnull String s) {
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
}
