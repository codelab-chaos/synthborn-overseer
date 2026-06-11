package com.codelabchaos.synthoverseer.tools.place;

import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.assetstore.map.BlockTypeAssetMap;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Captures and indexes block-id snapshots of an axis-aligned region, so any world-mutating
 * tool can record the original state into the {@link PlacementJournal} <em>before</em> it
 * writes, and {@code remove_placement} can later restore it.
 *
 * <p><b>Layout contract.</b> The returned array is row-major in {@code (x, y, z)} order:
 * {@code index = ((dx * dimY) + dy) * dimZ + dz}. {@link #index(int, int, int, int, int)}
 * is the single source of truth for that formula — capture and restore must agree on it.
 *
 * <p>Capture runs on the world thread (caller's responsibility) and reads via
 * {@code chunk.getBlock}. If any chunk in the region is unloaded the whole capture aborts
 * and returns {@code null}: a partial snapshot would silently corrupt a later restore, so we
 * prefer "not restorable" (LIFO {@code /undo} still works) over "restorable but wrong".
 */
public final class BlockSnapshots {
    private static final Logger LOG = Logger.getLogger(BlockSnapshots.class.getName());

    private BlockSnapshots() {}

    /** Row-major index into a {@code (dimX, dimY, dimZ)} snapshot for local offset (dx, dy, dz). */
    public static int index(int dx, int dy, int dz, int dimY, int dimZ) {
        return (dx * dimY + dy) * dimZ + dz;
    }

    /**
     * Snapshot the block ids in {@code [min, min+dim)} on each axis. Returns the row-major
     * array (see {@link #index}), or {@code null} if a chunk was unloaded or capture threw —
     * callers treat {@code null} as "record the placement as non-restorable".
     */
    @Nullable
    public static int[] capture(@Nonnull World world,
                                int minX, int minY, int minZ,
                                int dimX, int dimY, int dimZ) {
        if (dimX <= 0 || dimY <= 0 || dimZ <= 0) return null;
        try {
            int[] out = new int[dimX * dimY * dimZ];
            for (int dx = 0; dx < dimX; dx++) {
                int wx = minX + dx;
                for (int dz = 0; dz < dimZ; dz++) {
                    int wz = minZ + dz;
                    long chunkKey = ChunkUtil.indexChunkFromBlock(wx, wz);
                    WorldChunk chunk = world.getChunkIfLoaded(chunkKey);
                    if (chunk == null) {
                        LOG.warning("[block-snapshot] abort: chunk not loaded at (" + wx + ",?," + wz + ")");
                        return null;
                    }
                    int lx = wx & 31;
                    int lz = wz & 31;
                    for (int dy = 0; dy < dimY; dy++) {
                        int wy = minY + dy;
                        if (wy < 0 || wy > 255) {
                            out[index(dx, dy, dz, dimY, dimZ)] = BlockType.EMPTY_ID;
                            continue;
                        }
                        int blockId;
                        try {
                            blockId = chunk.getBlock(lx, wy, lz);
                        } catch (Throwable t) {
                            blockId = BlockType.EMPTY_ID;
                        }
                        out[index(dx, dy, dz, dimY, dimZ)] = blockId;
                    }
                }
            }
            return out;
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[block-snapshot] capture threw", t);
            return null;
        }
    }

    /**
     * Restore a snapshot captured by {@link #capture}. Returns the number of blocks written;
     * skips unloaded chunks instead of throwing so cleanup commands can report partial success.
     */
    public static int restore(@Nonnull World world,
                              int minX, int minY, int minZ,
                              int dimX, int dimY, int dimZ,
                              @Nonnull int[] snapshotBlocks) {
        if (dimX <= 0 || dimY <= 0 || dimZ <= 0) return 0;
        BlockTypeAssetMap<String, BlockType> blockMap;
        try {
            blockMap = BlockType.getAssetMap();
        } catch (Throwable t) {
            blockMap = null;
        }
        int restored = 0;
        for (int dx = 0; dx < dimX; dx++) {
            int wx = minX + dx;
            for (int dz = 0; dz < dimZ; dz++) {
                int wz = minZ + dz;
                WorldChunk chunk = world.getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(wx, wz));
                if (chunk == null) continue;
                int lx = wx & 31;
                int lz = wz & 31;
                for (int dy = 0; dy < dimY; dy++) {
                    int wy = minY + dy;
                    if (wy < 0 || wy > 255) continue;
                    int idx = index(dx, dy, dz, dimY, dimZ);
                    if (idx < 0 || idx >= snapshotBlocks.length) continue;
                    int rawId = snapshotBlocks[idx];
                    try {
                        BlockType type = null;
                        if (blockMap != null) {
                            try { type = blockMap.getAsset(rawId); } catch (Throwable ignored) {}
                        }
                        if (type == null && rawId != BlockType.EMPTY_ID) continue;
                        chunk.setBlock(lx, wy, lz, rawId, type, 0, 0, 0);
                        restored++;
                    } catch (Throwable t) {
                        LOG.log(Level.FINE, "[block-snapshot] restore skipped block", t);
                    }
                }
                chunk.markNeedsSaving();
            }
        }
        return restored;
    }
}
