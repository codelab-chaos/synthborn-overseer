package com.codelabchaos.synthoverseer.tools.place.ground;

import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Shared "what is the player looking at?" raycast. Extracted from
 * {@code SurroundingsTool.marchRay} so PlayerInfoProvider can use it (always-on gaze
 * context), and future tools (confirm dialog, attach-light-at-gaze, highlight-at-gaze,
 * etc.) can reuse it without re-implementing.
 *
 * <p>The ray starts at the eye position, walks in the player's facing direction in
 * {@link #RAY_STEP}-block increments until a non-air voxel hits OR {@code maxDistance} is
 * exceeded OR an unloaded chunk is reached. Block-entity overlays (candles, torches, signs
 * placed as block entities, not raw voxels) are detected via
 * {@code WorldChunk.getBlockComponentEntity}.
 *
 * <h2>Threading</h2>
 *
 * Must run on the world thread — uses {@code World.getChunkIfLoaded} +
 * {@code WorldChunk.getBlock}. PlayerInfoProvider's callers already run gather() on the
 * world thread (PromptPipeline arranges this), so no hop needed inside provider use.
 */
public final class GazeRaycast {

    /** Step size in blocks. Smaller = more accurate at thin overlays, more chunk reads. */
    private static final double RAY_STEP = 0.5;

    /** Hytale world Y bounds (matches TerrainScanner). */
    private static final int WORLD_Y_MIN = 0;
    private static final int WORLD_Y_MAX = 255;

    private GazeRaycast() {}

    /**
     * Hit record. {@code blockId} is the raw int from {@code WorldChunk.getBlock}; for
     * block-entity overlays ({@code blockName == "BlockEntity"}) the id is the underlying
     * cell's id (typically {@link BlockType#EMPTY_ID}).
     */
    public record Hit(
            int blockId,
            @Nonnull String blockName,
            int x, int y, int z,
            double distance) {}

    /**
     * Cast a ray from {@code eye} in the direction the {@code rotation} faces. Returns the
     * first non-air hit within {@code maxDistance} blocks, or {@code null} if the ray
     * exits the world / hits an unloaded chunk / runs out of distance.
     *
     * @param world  world to read chunks from
     * @param eye  starting world coord (use player's transform position, or
     *             {@code position + eye-height-offset} if you want eye-level)
     * @param rotation  player rotation (yaw/pitch in degrees)
     * @param maxDistance  cap in blocks; values up to 1000+ are fine — the loop terminates
     *                     on first hit so empty open-sky calls pay the full step cost only
     *                     when there's nothing to hit
     * @param names  resolver for the int → block-name field
     */
    @Nullable
    public static Hit firstHit(@Nonnull World world,
                                @Nonnull Vector3d eye,
                                @Nonnull Rotation3f rotation,
                                int maxDistance,
                                @Nonnull BlockNameRegistry names) {
        if (maxDistance <= 0) return null;

        // Forward vector derivation identical to SurroundingsTool's camera-view code. Hytale
        // uses +x east, +y up, +z south; yaw=0 looks along -z.
        double yawRad = Math.toRadians(rotation.yaw());
        double pitchRad = Math.toRadians(rotation.pitch());
        double cosP = Math.cos(pitchRad);
        double sinP = Math.sin(pitchRad);
        double cosY = Math.cos(yawRad);
        double sinY = Math.sin(yawRad);
        double dx = -sinY * cosP;
        double dy = -sinP;
        double dz = -cosY * cosP;

        // Local caches so re-reads of the same chunk during a long ray don't repeat the
        // lookup. Same shape as SurroundingsTool.marchRay.
        Map<Long, WorldChunk> chunkCache = new HashMap<>();
        Set<Long> unloadedSeen = new HashSet<>();

        int steps = (int) Math.ceil(maxDistance / RAY_STEP);
        int lastBx = Integer.MIN_VALUE, lastBy = Integer.MIN_VALUE, lastBz = Integer.MIN_VALUE;
        for (int i = 1; i <= steps; i++) {
            double d = i * RAY_STEP;
            double x = eye.x + dx * d;
            double y = eye.y + dy * d;
            double z = eye.z + dz * d;
            int bx = (int) Math.floor(x);
            int by = (int) Math.floor(y);
            int bz = (int) Math.floor(z);
            // Skip the step if we haven't entered a new voxel.
            if (bx == lastBx && by == lastBy && bz == lastBz) continue;
            lastBx = bx; lastBy = by; lastBz = bz;

            // World floor/ceiling = effectively a hit (the ray's out of the world).
            if (by < WORLD_Y_MIN || by > WORLD_Y_MAX) {
                return new Hit(BlockType.EMPTY_ID, "world_edge", bx, by, bz, d);
            }

            long chunkKey = ChunkUtil.indexChunkFromBlock(bx, bz);
            WorldChunk chunk = chunkCache.get(chunkKey);
            if (chunk == null) {
                if (unloadedSeen.contains(chunkKey)) return null;
                chunk = world.getChunkIfLoaded(chunkKey);
                if (chunk == null) {
                    unloadedSeen.add(chunkKey);
                    return null;
                }
                chunkCache.put(chunkKey, chunk);
            }
            int lx = bx & 31;
            int lz = bz & 31;
            int blockId;
            try {
                blockId = chunk.getBlock(lx, by, lz);
            } catch (Throwable t) {
                return null;
            }
            if (blockId != BlockType.EMPTY_ID) {
                String name = names.name(blockId);
                return new Hit(blockId, name, bx, by, bz, d);
            }
            // Air voxel — but check for a block-entity overlay (candles / torches / signs
            // are placed as block entities on top of air cells).
            try {
                if (chunk.getBlockComponentEntity(lx, by, lz) != null) {
                    return new Hit(BlockType.EMPTY_ID, "BlockEntity", bx, by, bz, d);
                }
            } catch (Throwable ignored) {
                // Fall through; continue the ray.
            }
        }
        return null;
    }
}
