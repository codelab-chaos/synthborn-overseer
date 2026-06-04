package com.codelabchaos.synthoverseer.tools.place;

import com.hypixel.hytale.assetstore.map.BlockTypeAssetMap;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Temporary, reversible block-shell renderer for pending prefab previews.
 *
 * <p>This is deliberately independent of {@link PrefabPreviewStore}: the preview controller
 * should survive renderer swaps. Today the renderer writes a sparse fullbright shell; later it
 * can be replaced with non-collidable ghost blocks, particles, or a client-only hologram.
 */
public final class PrefabPreviewGhostRenderer {
    private static final Logger LOG = Logger.getLogger(PrefabPreviewGhostRenderer.class.getName());

    private static final String MARKER_BLOCK = "Build_Lightsource_Yellow";
    private static final int MAX_MARKERS = 256;

    private final Map<UUID, Ghost> active = new LinkedHashMap<>();

    @Nonnull
    public synchronized Result render(@Nonnull UUID uuid,
                                      @Nonnull World world,
                                      int minX, int minY, int minZ,
                                      int maxX, int maxY, int maxZ) {
        Result cleared = clear(uuid, world);
        if (!cleared.ok() && cleared.failed() > 0) {
            LOG.warning("[prefab-preview-ghost] previous ghost clear had failures: " + cleared.failed());
        }

        BlockType markerType;
        int markerId;
        try {
            markerType = BlockType.fromString(MARKER_BLOCK);
            markerId = BlockType.getBlockIdOrUnknown(MARKER_BLOCK, "prefab preview ghost", new Object[0]);
        } catch (Throwable t) {
            return Result.error("marker block unavailable: " + safe(t.getMessage()));
        }
        if (markerType == null || markerType.isUnknown() || markerId == BlockType.UNKNOWN_ID) {
            return Result.error("marker block is unknown: " + MARKER_BLOCK);
        }

        List<Coord> coords = shellCoords(minX, minY, minZ, maxX, maxY, maxZ);
        List<SavedBlock> saved = new ArrayList<>(coords.size());
        int placed = 0;
        int failed = 0;
        for (Coord c : coords) {
            if (c.y() < 0 || c.y() > 255) {
                failed++;
                continue;
            }
            WorldChunk chunk = world.getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(c.x(), c.z()));
            if (chunk == null) {
                failed++;
                continue;
            }
            int lx = c.x() & 31;
            int lz = c.z() & 31;
            int original;
            try {
                original = chunk.getBlock(lx, c.y(), lz);
            } catch (Throwable t) {
                original = BlockType.EMPTY_ID;
            }
            try {
                chunk.setBlock(lx, c.y(), lz, markerId, markerType, 0, 0, 0);
                chunk.markNeedsSaving();
                saved.add(new SavedBlock(c.x(), c.y(), c.z(), original));
                placed++;
            } catch (Throwable t) {
                LOG.log(Level.FINE, "[prefab-preview-ghost] setBlock failed at "
                        + c.x() + "," + c.y() + "," + c.z(), t);
                failed++;
            }
        }

        if (!saved.isEmpty()) {
            active.put(uuid, new Ghost(saved));
        }
        return new Result(placed > 0, placed, failed,
                placed > 0 ? "rendered " + placed + " ghost markers" : "no ghost markers rendered");
    }

    @Nonnull
    public synchronized Result clear(@Nonnull UUID uuid, @Nonnull World world) {
        Ghost ghost = active.remove(uuid);
        if (ghost == null) {
            return new Result(true, 0, 0, "no active ghost");
        }

        BlockTypeAssetMap<String, BlockType> blockMap;
        try {
            blockMap = BlockType.getAssetMap();
        } catch (Throwable t) {
            return Result.error("BlockType asset map unavailable: " + safe(t.getMessage()));
        }
        if (blockMap == null) {
            return Result.error("BlockType asset map is null");
        }

        int restored = 0;
        int failed = 0;
        for (SavedBlock b : ghost.blocks()) {
            if (b.y() < 0 || b.y() > 255) {
                failed++;
                continue;
            }
            WorldChunk chunk = world.getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(b.x(), b.z()));
            if (chunk == null) {
                failed++;
                continue;
            }
            BlockType originalType = null;
            if (b.blockId() != BlockType.EMPTY_ID) {
                try {
                    originalType = blockMap.getAsset(b.blockId());
                } catch (Throwable ignored) {
                    originalType = null;
                }
                if (originalType == null) {
                    failed++;
                    continue;
                }
            }
            try {
                chunk.setBlock(b.x() & 31, b.y(), b.z() & 31, b.blockId(), originalType, 0, 0, 0);
                chunk.markNeedsSaving();
                restored++;
            } catch (Throwable t) {
                LOG.log(Level.FINE, "[prefab-preview-ghost] restore failed at "
                        + b.x() + "," + b.y() + "," + b.z(), t);
                failed++;
            }
        }
        return new Result(failed == 0, restored, failed,
                "restored " + restored + " ghost markers");
    }

    @Nonnull
    private static List<Coord> shellCoords(int minX, int minY, int minZ,
                                           int maxX, int maxY, int maxZ) {
        int loX = Math.min(minX, maxX);
        int hiX = Math.max(minX, maxX);
        int loY = Math.min(minY, maxY);
        int hiY = Math.max(minY, maxY);
        int loZ = Math.min(minZ, maxZ);
        int hiZ = Math.max(minZ, maxZ);

        LinkedHashMap<String, Coord> out = new LinkedHashMap<>();
        int stepX = stepFor(hiX - loX + 1);
        int stepY = stepFor(hiY - loY + 1);
        int stepZ = stepFor(hiZ - loZ + 1);

        for (int x = loX; x <= hiX; x += stepX) {
            add(out, x, loY, loZ);
            add(out, x, loY, hiZ);
            add(out, x, hiY, loZ);
            add(out, x, hiY, hiZ);
        }
        for (int z = loZ; z <= hiZ; z += stepZ) {
            add(out, loX, loY, z);
            add(out, hiX, loY, z);
            add(out, loX, hiY, z);
            add(out, hiX, hiY, z);
        }
        for (int y = loY; y <= hiY; y += stepY) {
            add(out, loX, y, loZ);
            add(out, hiX, y, loZ);
            add(out, loX, y, hiZ);
            add(out, hiX, y, hiZ);
        }

        add(out, loX, loY, loZ);
        add(out, loX, loY, hiZ);
        add(out, hiX, loY, loZ);
        add(out, hiX, loY, hiZ);
        add(out, loX, hiY, loZ);
        add(out, loX, hiY, hiZ);
        add(out, hiX, hiY, loZ);
        add(out, hiX, hiY, hiZ);

        return new ArrayList<>(out.values());
    }

    private static int stepFor(int length) {
        if (length <= 16) return 1;
        return Math.max(2, (int) Math.ceil(length / 16.0));
    }

    private static void add(@Nonnull Map<String, Coord> out, int x, int y, int z) {
        if (out.size() >= MAX_MARKERS) return;
        out.put(x + "," + y + "," + z, new Coord(x, y, z));
    }

    @Nonnull
    private static String safe(String s) {
        return s == null ? "<no message>" : s;
    }

    public record Result(boolean ok, int placedOrRestored, int failed, @Nonnull String message) {
        @Nonnull
        static Result error(@Nonnull String message) {
            return new Result(false, 0, 0, message);
        }
    }

    private record Ghost(@Nonnull List<SavedBlock> blocks) {}
    private record SavedBlock(int x, int y, int z, int blockId) {}
    private record Coord(int x, int y, int z) {}
}
