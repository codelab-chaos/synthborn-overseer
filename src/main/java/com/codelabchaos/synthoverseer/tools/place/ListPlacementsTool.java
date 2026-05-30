package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Return the calling player's recent prefab placements (newest first), as recorded by
 * {@link PlacePrefabTool} into {@link PlacementJournal}. Read-only.
 *
 * <p>Lets the LLM answer "what did you put down?" / "show me the last few prefabs" without
 * grepping the server log. Pairs with {@code undo_last_placement} for stack semantics.
 *
 * <p>Result shape:
 * <pre>{@code
 * {
 *   "total": 3,
 *   "placements": [
 *     {
 *       "id": 7,
 *       "prefab_id": "Dungeon/Goblin_Lair/Prefabs_Goblin/Houses/Basalt_1/Goblin_Lair_Houses_Basalt_1_001",
 *       "origin": [-159, 117, 69],
 *       "size":   [7, 7, 7],
 *       "placed_at_ms": 1780012456789
 *     }
 *   ]
 * }
 * }</pre>
 */
public final class ListPlacementsTool implements Tool {

    private static final Logger LOG = Logger.getLogger(ListPlacementsTool.class.getName());

    public static final String NAME = "list_placements";

    private static final int DEFAULT_LIMIT = 10;
    private static final int HARD_MAX_LIMIT = PlacementJournal.MAX_ENTRIES_PER_PLAYER;
    private static final long WORLD_HOP_TIMEOUT_MS = 5_000L;

    private static final String DESCRIPTION =
            "List the calling player's recent placements (newest first) — every kind the "
                    + "Overseer makes: blocks, prefabs, buildings, villages, paths, and builder "
                    + "edits. Each entry has an id, kind, label, origin, and whether it's "
                    + "selectively restorable. Use this when the player asks 'what did you put "
                    + "down?', 'show me what you placed', or before undo_last_placement to "
                    + "confirm what would be undone. (The recent-placements context already "
                    + "summarises the latest few each turn — call this for the full stack or "
                    + "exact ids.) The journal is in-memory and per-player; placements made "
                    + "before the last server restart are not recorded.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":" + HARD_MAX_LIMIT
                    + ",\"description\":\"Max entries to return (default " + DEFAULT_LIMIT
                    + ", capped at " + HARD_MAX_LIMIT + ").\"}"
                    + "},"
                    + "\"required\":[]}";

    private final PlacementJournal journal;

    public ListPlacementsTool(@Nonnull PlacementJournal journal) {
        this.journal = journal;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return "{\"error\":\"no player context — list_placements requires an in-game caller\"}";
        }
        int limit = clamp(intArg(args, "limit", DEFAULT_LIMIT), 1, HARD_MAX_LIMIT);

        CompletableFuture<UUID> uuidFuture = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                PlayerRef sender = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
                uuidFuture.complete(sender == null ? null : sender.getUuid());
            } catch (Throwable t) {
                uuidFuture.completeExceptionally(t);
            }
        });
        UUID playerUuid;
        try {
            playerUuid = uuidFuture.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[list_placements] world-hop for player uuid failed", t);
            return "{\"error\":\"could not resolve player uuid: " + escape(String.valueOf(t.getMessage())) + "\"}";
        }
        if (playerUuid == null) {
            return "{\"error\":\"caller has no PlayerRef component\"}";
        }

        List<PlacementJournal.Entry> recent = journal.recent(playerUuid, limit);
        int total = journal.size(playerUuid);

        StringBuilder b = new StringBuilder(64 + recent.size() * 160);
        b.append('{');
        b.append("\"total\":").append(total).append(',');
        b.append("\"shown\":").append(recent.size()).append(',');
        b.append("\"placements\":[");
        for (int i = 0; i < recent.size(); i++) {
            if (i > 0) b.append(',');
            PlacementJournal.Entry e = recent.get(i);
            b.append('{');
            b.append("\"id\":").append(e.id());
            b.append(",\"kind\":\"").append(escape(e.kind())).append('"');
            b.append(",\"label\":\"").append(escape(e.label())).append('"');
            b.append(",\"origin\":[").append(e.originX()).append(',').append(e.originY()).append(',').append(e.originZ()).append(']');
            if (e.sizeX() != 0 || e.sizeY() != 0 || e.sizeZ() != 0) {
                b.append(",\"size\":[").append(e.sizeX()).append(',').append(e.sizeY()).append(',').append(e.sizeZ()).append(']');
            }
            b.append(",\"placed_at_ms\":").append(e.placedAtMillis());
            b.append(",\"restorable\":").append(e.isRestorable());
            b.append('}');
        }
        b.append("]}");
        return b.toString();
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(v, hi)); }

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
