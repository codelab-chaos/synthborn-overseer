package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.prefab.PrefabStore;
import com.hypixel.hytale.server.core.prefab.selection.standard.BlockSelection;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import org.joml.Vector3d;
import org.joml.Vector3i;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Place a Hytale-shipped or user-saved prefab in the world at (or near) the player. The
 * first M4 / Epic A primitive that lets the LLM choose from the 7,825 built-in prefabs
 * (catalog indexed at {@code docs/hytale-prefabs-index.json} and grouped at
 * {@code docs/hytale-prefabs.md}) and materialise one as a unit.
 *
 * <h2>Lookup order</h2>
 *
 * <ol>
 *   <li>{@code PrefabStore.getAssetPrefab(id)} — covers the 7,825 built-ins (those tagged
 *       {@code [HytaleAssets]} in {@code /prefab list}).</li>
 *   <li>{@code PrefabStore.getServerPrefab(id)} — covers anything saved via {@code /prefab save}
 *       or our future {@code save_prefab} tool.</li>
 * </ol>
 *
 * Whichever returns a non-null {@link BlockSelection} first wins. Failure mode is a clean
 * {@code {"error":"prefab '<id>' not found"}} the LLM can recover from.
 *
 * <h2>Id format</h2>
 *
 * Either of these is accepted (we normalise):
 *
 * <ul>
 *   <li>{@code Trees/Wisteria/Stage_1/Wisteria_Stage1_001.prefab.json}</li>
 *   <li>{@code Trees/Wisteria/Stage_1/Wisteria_Stage1_001}</li>
 *   <li>{@code /Trees/Wisteria/Stage_1/Wisteria_Stage1_001}</li>
 * </ul>
 *
 * The catalog index emits the bare form (no extension); we strip {@code .prefab.json} and
 * leading slashes defensively.
 *
 * <h2>Safety</h2>
 *
 * <ul>
 *   <li>Default-deny via the tool registry.</li>
 *   <li>Player offsets clamped to ±{@link #MAX_OFFSET} blocks from the calling player.</li>
 *   <li>Sender = the calling player. Permissions track real player rights.</li>
 *   <li>Audit log every placement: who, what, where, prefab id.</li>
 *   <li>No rotation in v0 — the LLM should pick a prefab that already faces the right way.
 *       Rotation comes as a follow-up.</li>
 * </ul>
 */
public final class PlacePrefabTool implements Tool {

    private static final Logger LOG = Logger.getLogger(PlacePrefabTool.class.getName());

    public static final String NAME = "place_prefab";

    private static final int MAX_OFFSET = 16;
    private static final long WORLD_HOP_TIMEOUT_MS = 8_000L;

    private final com.codelabchaos.synthoverseer.tools.prefab.PrefabCatalog catalog;
    private final PlacementJournal journal;

    public PlacePrefabTool(@Nonnull com.codelabchaos.synthoverseer.tools.prefab.PrefabCatalog catalog,
                           @Nonnull PlacementJournal journal) {
        this.catalog = catalog;
        this.journal = journal;
    }

    private static final String DESCRIPTION =
            "Place a single Hytale prefab in the world. Choose from the 7,825 built-in "
                    + "Hytale prefabs (cave formations, dungeon rooms, trees, rocks, plants, "
                    + "and biome-themed buildings under Monuments/Incidental) or any prefab "
                    + "you saved previously. Browse the catalog at docs/hytale-prefabs.md "
                    + "(grouped by category) or via search_prefabs once that tool is wired. "
                    + "The id is the path under _Assets/Server/Prefabs/ minus the "
                    + ".prefab.json extension — e.g. \"Trees/Wisteria/Stage_1/Wisteria_Stage1_001\". "
                    + "Default placement is at the player's position; dx/dy/dz offsets shift "
                    + "from there (clamped to +/-" + MAX_OFFSET + ").";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"prefab_id\":{\"type\":\"string\",\"description\":\"Path under "
                    + "_Assets/Server/Prefabs/ without the .prefab.json suffix. Example: "
                    + "\\\"Monuments/Incidental/Grasslands/Houses/Plains/Incidental_Grasslands_Plains_001\\\".\"},"
                    + "\"dx\":{\"type\":\"integer\",\"description\":\"X offset from the "
                    + "player's position; capped at +/-" + MAX_OFFSET + ". Default 0.\"},"
                    + "\"dy\":{\"type\":\"integer\",\"description\":\"Y offset from the "
                    + "player's position; capped at +/-" + MAX_OFFSET + ". Default 0.\"},"
                    + "\"dz\":{\"type\":\"integer\",\"description\":\"Z offset from the "
                    + "player's position; capped at +/-" + MAX_OFFSET + ". Default 0.\"}"
                    + "},"
                    + "\"required\":[\"prefab_id\"]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isToolEnabled(NAME, true);
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return "{\"error\":\"no player context — place_prefab requires an in-game caller\"}";
        }

        Object rawId = args.get("prefab_id");
        if (!(rawId instanceof String s) || s.isBlank()) {
            return "{\"error\":\"missing or empty 'prefab_id' argument\"}";
        }
        String prefabId = normaliseId(s);

        int dx = clampOffset(intArg(args, "dx", 0));
        int dy = clampOffset(intArg(args, "dy", 0));
        int dz = clampOffset(intArg(args, "dz", 0));

        World world = context.world();
        Store<EntityStore> store = context.store();

        CompletableFuture<String> result = new CompletableFuture<>();
        world.execute(() -> {
            try {
                result.complete(placeOnWorldThread(playerEntity, store, world, prefabId, dx, dy, dz));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });

        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_prefab] world-hop failed", t);
            return "{\"error\":\"world-thread hop failed: "
                    + escapeJson(String.valueOf(t.getMessage())) + "\"}";
        }
    }

    /** Runs on the world thread. Reads player pos, looks up prefab, places. */
    @Nonnull
    private String placeOnWorldThread(@Nonnull Ref<EntityStore> playerEntity,
                                      @Nonnull Store<EntityStore> store,
                                      @Nonnull World world,
                                      @Nonnull String prefabId,
                                      int dx, int dy, int dz) {
        PlayerRef sender = store.getComponent(playerEntity, PlayerRef.getComponentType());
        if (sender == null) {
            return "{\"error\":\"caller has no PlayerRef component — cannot place as that sender\"}";
        }
        TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
        if (transform == null) {
            return "{\"error\":\"player has no TransformComponent — cannot determine position\"}";
        }
        Vector3d pos = transform.getPosition();
        int targetX = (int) Math.floor(pos.x) + dx;
        int targetY = (int) Math.floor(pos.y) + dy;
        int targetZ = (int) Math.floor(pos.z) + dz;

        BlockSelection selection = resolvePrefab(prefabId);
        if (selection == null) {
            return "{\"error\":\"prefab '" + escapeJson(prefabId) + "' not found in asset store or server-saved catalog\"}";
        }

        // Snapshot the bounding box BEFORE placing so remove_placement can restore arbitrary
        // entries N turns later. The catalog gives us the footprint relative to the prefab's
        // anchor; absolute box = [target + min, target + max].
        String bareIdForCatalog = prefabId.endsWith(".prefab.json")
                ? prefabId.substring(0, prefabId.length() - ".prefab.json".length())
                : prefabId;
        com.codelabchaos.synthoverseer.tools.prefab.PrefabCatalog.Entry catEntry = catalog.get(bareIdForCatalog);
        int snapMinX = targetX, snapMinY = targetY, snapMinZ = targetZ;
        int snapDimX = 0, snapDimY = 0, snapDimZ = 0;
        int[] snapshotBlocks = null;
        if (catEntry != null && catEntry.footprint() != null) {
            int[] mn = catEntry.footprint().min();
            int[] sz = catEntry.footprint().size();
            snapMinX = targetX + mn[0];
            snapMinY = targetY + mn[1];
            snapMinZ = targetZ + mn[2];
            snapDimX = sz[0];
            snapDimY = sz[1];
            snapDimZ = sz[2];
            int volume = snapDimX * snapDimY * snapDimZ;
            if (snapDimX > 0 && snapDimY > 0 && snapDimZ > 0
                    && volume > 0 && volume <= PlacementJournal.MAX_SNAPSHOT_VOLUME) {
                snapshotBlocks = captureSnapshot(world, snapMinX, snapMinY, snapMinZ,
                        snapDimX, snapDimY, snapDimZ);
                if (snapshotBlocks == null) {
                    LOG.warning("[place_prefab] snapshot capture returned null for prefab="
                            + prefabId + " volume=" + volume + " — placement will be LIFO-undo-only");
                }
            } else if (volume > PlacementJournal.MAX_SNAPSHOT_VOLUME) {
                LOG.info("[place_prefab] skipping snapshot for prefab=" + prefabId
                        + " volume=" + volume + " (> "
                        + PlacementJournal.MAX_SNAPSHOT_VOLUME + " cap) — LIFO undo only");
            }
        }

        Vector3i origin = new Vector3i(targetX, targetY, targetZ);
        long t0 = System.nanoTime();
        try {
            // BlockMask null = no mask, default overwrite behavior. Same shape as
            // /prefab load does internally.
            selection.place(sender, world, origin, null);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_prefab] place threw for id=" + prefabId, t);
            return "{\"error\":\"BlockSelection.place threw: "
                    + escapeJson(String.valueOf(t.getMessage())) + "\"}";
        }
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;

        String who = safeUsername(sender);
        LOG.info("[place_prefab] by=" + who + " prefab=" + prefabId
                + " origin=(" + targetX + "," + targetY + "," + targetZ + ")"
                + " elapsed=" + elapsedMs + "ms");

        // Record in the per-player journal so list_placements / undo_last_placement /
        // remove_placement can find it. The snapshot (if captured above) was taken pre-place,
        // so it represents the original world state in the prefab's bounding box.
        long journalId = 0L;
        try {
            int[] size = (catEntry != null && catEntry.footprint() != null)
                    ? catEntry.footprint().size() : null;
            java.util.UUID playerUuid = sender.getUuid();
            if (playerUuid != null) {
                journalId = journal.append(playerUuid, bareIdForCatalog,
                        targetX, targetY, targetZ, size,
                        snapMinX, snapMinY, snapMinZ,
                        snapDimX, snapDimY, snapDimZ,
                        snapshotBlocks);
            }
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_prefab] journal append failed (non-fatal)", t);
        }

        StringBuilder b = new StringBuilder(224);
        b.append("{\"placed\":true");
        b.append(",\"prefab_id\":\"").append(escapeJson(prefabId)).append('"');
        b.append(",\"origin\":[").append(targetX).append(',').append(targetY).append(',').append(targetZ).append(']');
        b.append(",\"elapsed_ms\":").append(elapsedMs);
        if (journalId > 0) b.append(",\"journal_id\":").append(journalId);
        b.append(",\"restorable\":").append(snapshotBlocks != null);
        b.append('}');
        return b.toString();
    }

    /**
     * Read every block id in {@code [minX, minX+dimX) x [minY, minY+dimY) x [minZ, minZ+dimZ)}
     * into a row-major int array. Must be called on the world thread (uses
     * {@code world.getChunkIfLoaded} + {@code chunk.getBlock}).
     *
     * <p>Returns {@code null} if any chunk in the region isn't loaded — we'd rather skip the
     * snapshot than capture a partial one and silently corrupt the restore later.
     */
    @javax.annotation.Nullable
    private static int[] captureSnapshot(@Nonnull World world,
                                         int minX, int minY, int minZ,
                                         int dimX, int dimY, int dimZ) {
        try {
            int total = dimX * dimY * dimZ;
            int[] out = new int[total];
            for (int dx = 0; dx < dimX; dx++) {
                int wx = minX + dx;
                for (int dz = 0; dz < dimZ; dz++) {
                    int wz = minZ + dz;
                    long chunkKey = ChunkUtil.indexChunkFromBlock(wx, wz);
                    WorldChunk chunk = world.getChunkIfLoaded(chunkKey);
                    if (chunk == null) {
                        LOG.warning("[place_prefab] snapshot abort: chunk not loaded at ("
                                + wx + ",?," + wz + ")");
                        return null;
                    }
                    int lx = wx & 31;
                    int lz = wz & 31;
                    for (int dy = 0; dy < dimY; dy++) {
                        int wy = minY + dy;
                        if (wy < 0 || wy > 255) {
                            out[(dx * dimY + dy) * dimZ + dz] = BlockType.EMPTY_ID;
                            continue;
                        }
                        int blockId;
                        try {
                            blockId = chunk.getBlock(lx, wy, lz);
                        } catch (Throwable t) {
                            blockId = BlockType.EMPTY_ID;
                        }
                        out[(dx * dimY + dy) * dimZ + dz] = blockId;
                    }
                }
            }
            return out;
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_prefab] captureSnapshot threw", t);
            return null;
        }
    }

    /**
     * Try the default-pack asset store, then any-pack lookup, then the server-saved catalog.
     * Returns null only if all three miss. Per Hytale docs, {@code getAssetPrefab} and
     * {@code getServerPrefab} are {@code @Nonnull} and throw {@code PrefabLoadException}
     * when the file is missing — so we wrap them with a catching helper. We log the throw
     * reason at WARNING the first time per lookup chain so prefab-not-found becomes a
     * diagnosable signal in the server log, not silent.
     */
    private static BlockSelection resolvePrefab(@Nonnull String id) {
        PrefabStore store;
        try {
            store = PrefabStore.get();
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_prefab] PrefabStore.get() failed", t);
            return null;
        }
        BlockSelection sel = tryLookup(store::getAssetPrefab, id, "getAssetPrefab");
        if (sel != null) return sel;
        sel = tryLookup(store::getAssetPrefabFromAnyPack, id, "getAssetPrefabFromAnyPack");
        if (sel != null) return sel;
        return tryLookup(store::getServerPrefab, id, "getServerPrefab");
    }

    @javax.annotation.Nullable
    private static BlockSelection tryLookup(@Nonnull java.util.function.Function<String, BlockSelection> lookup,
                                            @Nonnull String id,
                                            @Nonnull String which) {
        try {
            return lookup.apply(id);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_prefab] " + which + "('" + id + "') threw: " + t.getMessage());
            return null;
        }
    }

    /**
     * Normalise the LLM-supplied id to the form {@code PrefabStore.getAssetPrefab} accepts:
     * relative path with {@code .prefab.json} suffix. The catalog index emits the bare form
     * (no extension) and the LLM may add a leading slash or drop/include the extension —
     * tolerate all variants and produce the canonical {@code "<path>.prefab.json"}.
     */
    @Nonnull
    private static String normaliseId(@Nonnull String raw) {
        String s = raw.trim();
        if (s.startsWith("/")) s = s.substring(1).trim();
        if (!s.endsWith(".prefab.json")) s = s + ".prefab.json";
        return s;
    }

    private static int clampOffset(int v) {
        if (v > MAX_OFFSET) return MAX_OFFSET;
        if (v < -MAX_OFFSET) return -MAX_OFFSET;
        return v;
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v == null) return fallback;
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    @Nonnull
    private static String safeUsername(@Nonnull PlayerRef pr) {
        try { return pr.getUsername(); } catch (Throwable t) { return "<unknown>"; }
    }

    @Nonnull
    private static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
