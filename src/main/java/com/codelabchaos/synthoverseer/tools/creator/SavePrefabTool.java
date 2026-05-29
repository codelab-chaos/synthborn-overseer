package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Persist the calling player's active {@link BuildingSpec} as both a Hytale-native
 * {@code .prefab.json} (via {@link PrefabHelper#save}) and a sidecar metadata entry in
 * {@link SavedPrefabCatalog} (Story 4.8). Closes the propose → revise → materialise loop's
 * memory side: once saved, the prefab can be re-placed via {@code place_prefab} and the
 * intent it was authored from is preserved for {@code propose_building} to riff on later.
 *
 * <h2>Two writes, one tool</h2>
 *
 * <ol>
 *   <li>Hytale-native serialisation via {@code PrefabStore.saveServerPrefab} —
 *       editor-compatible, {@code /prefab list} / {@code /prefab paste} work on it,
 *       future Hytale format updates apply for free.</li>
 *   <li>Sidecar metadata at {@code <save>/mods/synthoverseer/prefab_catalog.json} — style
 *       label + description + vibe_tags, footprint, blocks_used, rating, comments, plus
 *       the original {@link BuildingSpec} inlined so variants can derive from intent.</li>
 * </ol>
 *
 * If the .prefab.json write fails, the sidecar entry is skipped — partial saves would leave
 * orphaned metadata pointing at a file that doesn't exist.
 *
 * <h2>Naming</h2>
 *
 * The tool's {@code name} arg is what the player calls the building. We normalise via
 * {@link PrefabHelper#normaliseName} (strip leading/trailing slashes + {@code .prefab.json}
 * suffix) and prepend {@code "synthoverseer/"} so all Overseer outputs cluster under one
 * editor folder. Duplicate names overwrite (the LLM and player are in agreement on what to
 * call the latest version; preserving old saves is the catalog's job, not this tool's).
 *
 * <h2>Result shape</h2>
 *
 * <pre>{@code
 * { "ok": true,
 *   "summary": "Saved 'tudor_garden_shed' to synthoverseer/tudor_garden_shed (42 blocks, rating 3). place_prefab can re-place it.",
 *   "id": "tudor_garden_shed",
 *   "prefab_path": "synthoverseer/tudor_garden_shed",
 *   "block_count": 42,
 *   "rating": 3,
 *   "tags": ["residence","starter"] }
 * }</pre>
 */
public final class SavePrefabTool implements Tool {

    private static final Logger LOG = Logger.getLogger(SavePrefabTool.class.getName());

    public static final String NAME = "save_prefab";

    private static final long WORLD_HOP_TIMEOUT_MS = 8_000L;
    private static final String PREFAB_PREFIX = "synthoverseer/";
    private static final int DEFAULT_RATING = 3;

    /** Pre-flight + serialisation origin. The saved prefab's anchor relativizes the blocks. */
    private static final int PREFLIGHT_OX = 0;
    private static final int PREFLIGHT_OY = 64;
    private static final int PREFLIGHT_OZ = 0;

    private static final String DESCRIPTION =
            "Save the calling player's active BuildingSpec as a Hytale-native prefab AND a "
                    + "catalog metadata entry. After this, place_prefab can re-place the "
                    + "building anywhere, and future propose_building calls can riff on the "
                    + "saved style. Requires an active spec — call propose_building first. "
                    + "The name should be a short snake-case id (e.g. 'tudor_garden_shed'); "
                    + "duplicates overwrite. Optional tags help catalog search later; "
                    + "rating is 1-5 (defaults to 3 if omitted); comment is a one-line note "
                    + "from the player attached to the saved entry.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"name\":{\"type\":\"string\",\"description\":\"Stable id for the saved "
                    + "prefab. snake_case, no slashes, no .prefab.json suffix. Will be stored "
                    + "under synthoverseer/<name>.\"},"
                    + "\"tags\":{\"type\":\"array\",\"items\":{\"type\":\"string\"},"
                    + "\"description\":\"Optional free-text tags for catalog search "
                    + "(residence, military, two_story, etc.).\"},"
                    + "\"rating\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":5,"
                    + "\"description\":\"Operator rating 1-5. Defaults to 3 if omitted. "
                    + "Story 4.9 catalog-primed generation filters out low ratings.\"},"
                    + "\"comment\":{\"type\":\"string\",\"description\":\"Optional comment "
                    + "to attach as the first catalog entry — e.g. 'first decent Tudor'.\"}"
                    + "},"
                    + "\"required\":[\"name\"]}";

    private final CurrentSpecStore specStore;
    private final SavedPrefabCatalog catalog;

    public SavePrefabTool(@Nonnull CurrentSpecStore specStore,
                          @Nonnull SavedPrefabCatalog catalog) {
        this.specStore = specStore;
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return error("no player context — save_prefab requires an in-game caller");
        }

        Object rawName = args.get("name");
        if (!(rawName instanceof String s) || s.isBlank()) {
            return error("missing or empty 'name' argument");
        }
        String id = PrefabHelper.normaliseName(s);
        if (id.isEmpty()) {
            return error("name is blank after normalisation");
        }
        if (!ID_PATTERN.matcher(id).matches()) {
            return error("name '" + id + "' is not a valid id (lowercase alphanumeric + "
                    + "underscores + slashes; 2-64 chars)");
        }

        List<String> tags = extractStringList(args.get("tags"));
        int rating = clampRating(intArg(args, "rating", DEFAULT_RATING));
        String comment = strArg(args, "comment");

        // World-thread hop: resolve player UUID + username up front so we can read the
        // active spec by UUID and tag the saved_by field.
        PlayerInfo info;
        try {
            info = resolvePlayerInfo(context, playerEntity);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[save_prefab] world-hop for player info failed", t);
            return error("could not resolve player: " + String.valueOf(t.getMessage()));
        }
        if (info == null) {
            return error("caller has no PlayerRef component");
        }

        BuildingSpec spec = specStore.get(info.uuid);
        if (spec == null) {
            return error("no active spec for player — call propose_building first "
                    + "(or the 30-minute TTL expired)");
        }

        // Compile once for both the prefab write and the blocks_used metadata.
        List<BlockPlacement> placements;
        try {
            placements = SpecCompiler.compile(spec, PREFLIGHT_OX, PREFLIGHT_OY, PREFLIGHT_OZ);
        } catch (IllegalArgumentException e) {
            return error("spec compile failed: " + e.getMessage());
        }

        String prefabPath = PREFAB_PREFIX + id;
        PrefabHelper.SaveResult save = PrefabHelper.save(
                prefabPath, placements, PREFLIGHT_OX, PREFLIGHT_OY, PREFLIGHT_OZ, true);
        if (!save.ok()) {
            return error("prefab save failed: " + save.error());
        }

        // Sidecar entry. Initial comments include the optional inline comment if supplied.
        List<SavedPrefabCatalog.Comment> comments = new ArrayList<>();
        String nowIso = SavedPrefabCatalog.nowIso();
        if (comment != null && !comment.isBlank()) {
            comments.add(new SavedPrefabCatalog.Comment(info.username, nowIso, comment.trim()));
        }
        SavedPrefabCatalog.Entry entry = new SavedPrefabCatalog.Entry(
                id,
                spec.style(),
                spec.footprint().length(), spec.footprint().width(),
                spec.height(),
                save.blockCount(),
                tags,
                rating,
                comments,
                nowIso,
                info.username,
                prefabPath,
                "overseer",
                spec);
        catalog.put(entry);

        LOG.info("[save_prefab] by=" + info.username + " id=" + id
                + " blocks=" + save.blockCount() + " rating=" + rating
                + (tags.isEmpty() ? "" : " tags=" + tags)
                + (save.unknownIds().isEmpty() ? "" : " unknown_ids=" + save.unknownIds().size()));

        return buildOkResponse(entry, save);
    }

    @Nonnull
    private static String buildOkResponse(@Nonnull SavedPrefabCatalog.Entry entry,
                                          @Nonnull PrefabHelper.SaveResult save) {
        String summary = "Saved '" + entry.id() + "' to " + entry.prefabPath()
                + " (" + entry.blocksUsed() + " blocks, rating " + entry.rating()
                + (entry.tags().isEmpty() ? "" : ", tags=" + entry.tags())
                + "). place_prefab can re-place it.";

        StringBuilder b = new StringBuilder(384);
        b.append('{');
        b.append("\"ok\":true,");
        b.append("\"summary\":\"").append(esc(summary)).append("\",");
        b.append("\"id\":\"").append(esc(entry.id())).append("\",");
        b.append("\"prefab_path\":\"").append(esc(entry.prefabPath())).append("\",");
        b.append("\"block_count\":").append(entry.blocksUsed()).append(',');
        b.append("\"rating\":").append(entry.rating()).append(',');
        b.append("\"tags\":[");
        for (int i = 0; i < entry.tags().size(); i++) {
            if (i > 0) b.append(',');
            b.append('"').append(esc(entry.tags().get(i))).append('"');
        }
        b.append(']');
        if (!save.unknownIds().isEmpty()) {
            b.append(",\"unknown_ids\":[");
            for (int i = 0; i < save.unknownIds().size(); i++) {
                if (i > 0) b.append(',');
                b.append('"').append(esc(save.unknownIds().get(i))).append('"');
            }
            b.append(']');
        }
        b.append('}');
        return b.toString();
    }

    private record PlayerInfo(@Nonnull UUID uuid, @Nonnull String username) {}

    private static PlayerInfo resolvePlayerInfo(@Nonnull ToolCallContext ctx,
                                                @Nonnull Ref<EntityStore> playerEntity) throws Exception {
        CompletableFuture<PlayerInfo> f = new CompletableFuture<>();
        ctx.world().execute(() -> {
            try {
                PlayerRef sender = ctx.store().getComponent(playerEntity, PlayerRef.getComponentType());
                if (sender == null || sender.getUuid() == null) {
                    f.complete(null);
                    return;
                }
                String name;
                try { name = sender.getUsername(); } catch (Throwable t) { name = "<unknown>"; }
                f.complete(new PlayerInfo(sender.getUuid(), name == null ? "<unknown>" : name));
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return f.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    // ----- arg helpers --------------------------------------------------------------------

    private static final java.util.regex.Pattern ID_PATTERN =
            java.util.regex.Pattern.compile("^[a-z][a-z0-9_/-]{1,63}$");

    @Nonnull
    private static List<String> extractStringList(Object node) {
        if (!(node instanceof List<?> raw)) return List.of();
        List<String> out = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (item instanceof String s && !s.isBlank()) out.add(s.trim().toLowerCase(Locale.ROOT));
        }
        return out;
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    private static String strArg(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s : null;
    }

    private static int clampRating(int r) {
        if (r < 1) return 1;
        if (r > 5) return 5;
        return r;
    }

    @Nonnull
    private static String error(@Nonnull String message) {
        return "{\"ok\":false,\"error\":\"" + esc(message) + "\"}";
    }

    @Nonnull
    private static String esc(@Nonnull String s) {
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
