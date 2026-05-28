package com.codelabchaos.synthoverseer.tools.surroundings;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Read-only voxel snapshot in a sphere around the player. See Story 2.7 in
 * {@code overseer-sprint-board.md} for design + acceptance.
 *
 * <h2>What the LLM gets</h2>
 *
 * A compressed JSON summary — histogram of block counts in the sphere, top "notable" non-air
 * blocks with compass-octant + relative-y direction, and a per-y-layer dominant-block profile.
 * See {@link SurroundingsSummary} for the exact shape.
 *
 * <h2>Threading</h2>
 *
 * Tool execute runs on the {@code Overseer-LLM} executor thread (per {@link Tool}'s contract).
 * Both the player-position read (live {@link TransformComponent}) and the chunk block reads
 * touch store/chunk state and therefore must run on the world thread. We hop once via
 * {@code world.execute(...)} + {@link CompletableFuture} and do all the work inside that hop;
 * for radius 4 (~268 voxels) the whole scan completes in a few milliseconds, well under one
 * tick budget.
 *
 * <h2>Bounds & safety</h2>
 *
 * Radius is clamped to {@code [1, HARD_MAX_RADIUS]} (default 4 if the model omits it,
 * config-capped via {@code overseer.tool.query_surroundings.max_radius}). Unloaded chunks
 * are counted and skipped — we never force-load anything, and the result includes
 * {@code unloaded_chunks: N} so the LLM knows the snapshot is partial.
 */
public final class SurroundingsTool implements Tool {

    private static final Logger LOG = Logger.getLogger(SurroundingsTool.class.getName());

    public static final String NAME = "query_surroundings";

    /** Absolute hard cap; the config-driven max is clamped to this. */
    private static final int HARD_MAX_RADIUS = 8;
    private static final int DEFAULT_RADIUS = 4;
    private static final long WORLD_HOP_TIMEOUT_MS = 5_000L;

    private static final String DESCRIPTION =
            "Take a read-only voxel snapshot of the player's surroundings. Returns a JSON "
                    + "summary with a block-count histogram, the top notable (non-air) blocks "
                    + "with their rough compass-direction and distance, and a per-y-layer "
                    + "dominant-block profile. Use this when the player asks about what's "
                    + "around them, what biome / terrain they're in, what materials are nearby, "
                    + "or where to dig. One call per question — the snapshot is comprehensive.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"radius\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":" + HARD_MAX_RADIUS
                    + ",\"description\":\"Sphere radius in blocks (default 4). Higher = more "
                    + "context but more tokens; r=4 is usually plenty for 'what's near me?'\"}"
                    + "},"
                    + "\"required\":[]}";

    private final BlockNameRegistry names = new BlockNameRegistry();

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return "{\"error\":\"no player context — query_surroundings requires an in-game caller\"}";
        }

        int requestedRadius = parseRadius(args.get("radius"));
        // Hard-coded cap for now; per-tool config knobs (config.toolMaxRadius(NAME)) can be
        // wired in later — see Story 2.7 follow-ups.
        int radius = Math.max(1, Math.min(requestedRadius, HARD_MAX_RADIUS));

        World world = context.world();
        Store<EntityStore> store = context.store();

        CompletableFuture<String> result = new CompletableFuture<>();
        world.execute(() -> {
            try {
                result.complete(scanOnWorldThread(playerEntity, store, world, radius));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });

        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[query_surroundings] world-hop failed", t);
            return "{\"error\":\"world-thread hop failed: "
                    + escapeForJson(String.valueOf(t.getMessage())) + "\"}";
        }
    }

    /** Runs on the world thread. Reads player pos + chunks + voxels. */
    @Nonnull
    private String scanOnWorldThread(@Nonnull Ref<EntityStore> playerEntity,
                                     @Nonnull Store<EntityStore> store,
                                     @Nonnull World world,
                                     int radius) {
        TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
        if (transform == null) {
            return "{\"error\":\"player has no TransformComponent — cannot determine position\"}";
        }
        Vector3d pos = transform.getPosition();
        int cx = (int) Math.floor(pos.x);
        int cy = (int) Math.floor(pos.y);
        int cz = (int) Math.floor(pos.z);

        SurroundingsSummary summary = new SurroundingsSummary(cx, cy, cz, radius);
        int r2 = radius * radius;

        // Cache loaded chunks across voxel reads — almost every voxel hits the same handful
        // of chunks (r=4 sphere touches at most 9 chunks, often 1-3).
        Map<Long, WorldChunk> chunkCache = new HashMap<>(16);
        Map<Long, Boolean> unloadedSeen = new HashMap<>(4);

        long t0 = System.nanoTime();

        for (int dx = -radius; dx <= radius; dx++) {
            int wx = cx + dx;
            for (int dz = -radius; dz <= radius; dz++) {
                int wz = cz + dz;
                long chunkKey = ChunkUtil.indexChunkFromBlock(wx, wz);
                WorldChunk chunk = chunkCache.get(chunkKey);
                if (chunk == null) {
                    if (Boolean.TRUE.equals(unloadedSeen.get(chunkKey))) {
                        // Already known unloaded — skip the y-column.
                        for (int dy = -radius; dy <= radius; dy++) {
                            if (dx * dx + dy * dy + dz * dz <= r2) {
                                // Don't add per-voxel "unloaded" entries; one chunk count is enough.
                            }
                        }
                        continue;
                    }
                    chunk = world.getChunkIfLoaded(chunkKey);
                    if (chunk == null) {
                        unloadedSeen.put(chunkKey, Boolean.TRUE);
                        summary.noteUnloadedChunk();
                        continue;
                    }
                    chunkCache.put(chunkKey, chunk);
                }

                int lx = wx & 31;
                int lz = wz & 31;
                for (int dy = -radius; dy <= radius; dy++) {
                    if (dx * dx + dy * dy + dz * dz > r2) continue;
                    int wy = cy + dy;
                    if (wy < 0 || wy > 255) continue;   // y is bounded in chunk storage
                    int blockId;
                    try {
                        blockId = chunk.getBlock(lx, wy, lz);
                    } catch (Throwable t) {
                        // A bad coord shouldn't kill the whole scan.
                        LOG.log(Level.FINE, "[query_surroundings] getBlock failed at "
                                + wx + "," + wy + "," + wz, t);
                        continue;
                    }
                    String name = names.name(blockId);
                    boolean isAir = "Air".equals(name);
                    summary.addVoxel(wx, wy, wz, name, isAir);
                }
            }
        }

        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;
        LOG.info("[query_surroundings] r=" + radius + " cx,cy,cz=" + cx + "," + cy + "," + cz
                + " chunks-touched=" + (chunkCache.size() + unloadedSeen.size())
                + " unloaded=" + unloadedSeen.size()
                + " elapsed=" + elapsedMs + "ms"
                + " names-cached=" + names.cachedSize());

        return summary.toJson();
    }

    private static int parseRadius(Object raw) {
        if (raw == null) return DEFAULT_RADIUS;
        if (raw instanceof Number n) return n.intValue();
        if (raw instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return DEFAULT_RADIUS;
            }
        }
        return DEFAULT_RADIUS;
    }

    @Nonnull
    private static String escapeForJson(@Nonnull String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isToolEnabled(NAME, false);
    }
}
