package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Write tool: places one or more blocks of a single type in a configurable shape near the
 * player. Designed as the natural pair to {@code query_surroundings} — the LLM reads, decides
 * what to build, then writes via this tool.
 *
 * <h2>Shapes</h2>
 *
 * <ul>
 *   <li>{@code single} — one block at {@code player + (dx, dy, dz)}.</li>
 *   <li>{@code row}    — {@code length} blocks marching along the chosen horizontal axis
 *       ({@code "x"} or {@code "z"}), starting at the anchor.</li>
 *   <li>{@code column} — {@code length} blocks marching {@code +y}, starting at the anchor.</li>
 *   <li>{@code wall}   — {@code length × height} rectangle in the vertical plane perpendicular
 *       to {@code axis}. For {@code axis="z"}, the wall extends {@code +x} × {@code +y};
 *       for {@code axis="x"}, the wall extends {@code +z} × {@code +y}.</li>
 * </ul>
 *
 * <h2>Safety</h2>
 *
 * <ul>
 *   <li><b>Always overwrites.</b> No "skip if non-air" guard — placing on grass replaces the
 *       grass. This is the LLM-friendly semantic: one call to "build me a wall here" works
 *       regardless of what's currently there.</li>
 *   <li>Block name must validate via {@link BlockType#fromString} and not be {@code UNKNOWN}.</li>
 *   <li>Anchor offsets clamped to {@link #MAX_OFFSET} blocks from the player.</li>
 *   <li>Total placed-block count bounded to {@link #MAX_BLOCKS_PER_CALL} — anything bigger
 *       returns an error so the LLM can't accidentally place a 100×100 wall.</li>
 *   <li>Default-deny via the tool registry. Enable in config:
 *       {@code overseer.tool.place_blocks.enabled=true}.</li>
 * </ul>
 *
 * <h2>Threading</h2>
 *
 * Tool {@code execute} runs on the executor thread. Both the player-position read and the
 * chunk writes touch store state, so the body hops once to the world thread via
 * {@code world.execute(...)} + {@link CompletableFuture}. r=wall(8×8) = 64 writes fits inside
 * a single tick comfortably.
 */
public final class PlaceBlocksTool implements Tool {

    private static final Logger LOG = Logger.getLogger(PlaceBlocksTool.class.getName());

    public static final String NAME = "place_blocks";

    private static final int MAX_OFFSET = 16;
    private static final int MAX_BLOCKS_PER_CALL = 64;
    private static final long WORLD_HOP_TIMEOUT_MS = 5_000L;

    private static final String DESCRIPTION =
            "Place one or more blocks of a single type at an exact world anchor or near the player. Supports four shapes: "
                    + "single (one block), row (line along x or z), column (vertical line, +y), "
                    + "wall (vertical rectangle perpendicular to axis). Always overwrites — "
                    + "existing blocks at the target positions are replaced. Block ids are "
                    + "Hytale's snake_case names (e.g. \"Rock_Stone\", \"Wood_Trunk_Oak\"). "
                    + "Use x/y/z together for an exact absolute world anchor. If x/y/z are omitted, "
                    + "dx/dy/dz are relative to the player and capped at " + MAX_OFFSET
                    + " blocks. When x/y/z are supplied, dx/dy/dz are ignored. "
                    + "Total blocks per call is capped at " + MAX_BLOCKS_PER_CALL
                    + " — if you need a bigger structure, split into multiple calls or use a prefab. "
                    + "Examples: a torch right in front: shape=single, dx=1; a 5-block stone wall "
                    + "to the north: shape=wall, axis=z, length=5, height=1, dz=2. "
                    + "Every call is journaled and shows up in list_placements / the "
                    + "recent-placements context — reversible via undo_last_placement, "
                    + "remove_placement <id>, or Hytale's native /undo.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"block\":{\"type\":\"string\",\"description\":\"Hytale block id, e.g. "
                    + "\\\"Rock_Stone\\\", \\\"Wood_Trunk_Oak\\\". Must be a placeable block.\"},"
                    + "\"shape\":{\"type\":\"string\",\"enum\":[\"single\",\"row\",\"column\",\"wall\"],"
                    + "\"description\":\"Shape to place.\"},"
                    + "\"x\":{\"type\":\"integer\",\"description\":\"Absolute world X anchor. Use with y and z; ignores dx/dy/dz.\"},"
                    + "\"y\":{\"type\":\"integer\",\"description\":\"Absolute world Y anchor. Use with x and z; ignores dx/dy/dz.\"},"
                    + "\"z\":{\"type\":\"integer\",\"description\":\"Absolute world Z anchor. Use with x and y; ignores dx/dy/dz.\"},"
                    + "\"dx\":{\"type\":\"integer\",\"description\":\"X offset from player (default 0); "
                    + "capped at +/-" + MAX_OFFSET + ".\"},"
                    + "\"dy\":{\"type\":\"integer\",\"description\":\"Y offset from player (default 0); "
                    + "capped at +/-" + MAX_OFFSET + ".\"},"
                    + "\"dz\":{\"type\":\"integer\",\"description\":\"Z offset from player (default 0); "
                    + "capped at +/-" + MAX_OFFSET + ".\"},"
                    + "\"length\":{\"type\":\"integer\",\"minimum\":1,\"description\":\"Length for "
                    + "row/column/wall (default 1).\"},"
                    + "\"width\":{\"type\":\"integer\",\"minimum\":1,\"description\":\"Width for wall "
                    + "(default 1). Ignored for other shapes.\"},"
                    + "\"height\":{\"type\":\"integer\",\"minimum\":1,\"description\":\"Height for "
                    + "wall (default 1). Ignored for other shapes.\"},"
                    + "\"axis\":{\"type\":\"string\",\"enum\":[\"x\",\"z\"],\"description\":\"Axis "
                    + "direction for row/wall (default \\\"x\\\"). Wall extends along this axis × +y.\"}"
                    + "},"
                    + "\"required\":[\"block\",\"shape\"]}";

    /** Records each placement so it can be listed, selectively removed, and LIFO-undone. */
    private final PlacementJournal journal;

    public PlaceBlocksTool(@Nonnull PlacementJournal journal) {
        this.journal = journal;
    }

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
            return "{\"error\":\"no player context — place_blocks requires an in-game caller\"}";
        }

        String blockName = stringArg(args, "block", null);
        if (blockName == null || blockName.isBlank()) {
            return "{\"error\":\"missing 'block' argument\"}";
        }
        String shape = stringArg(args, "shape", "single").toLowerCase();
        Integer xArg = optionalInt(args, "x");
        Integer yArg = optionalInt(args, "y");
        Integer zArg = optionalInt(args, "z");
        boolean explicitAnchor = xArg != null || yArg != null || zArg != null;
        if (explicitAnchor && (xArg == null || yArg == null || zArg == null)) {
            return "{\"error\":\"x, y, and z must be supplied together for absolute placement\"}";
        }
        int dx = explicitAnchor ? 0 : clampOffset(intArg(args, "dx", 0));
        int dy = explicitAnchor ? 0 : clampOffset(intArg(args, "dy", 0));
        int dz = explicitAnchor ? 0 : clampOffset(intArg(args, "dz", 0));
        int length = Math.max(1, intArg(args, "length", 1));
        int width = Math.max(1, intArg(args, "width", 1));
        int height = Math.max(1, intArg(args, "height", 1));
        String axis = stringArg(args, "axis", "x").toLowerCase();
        if (!"x".equals(axis) && !"z".equals(axis)) axis = "x";

        // Resolve block type before hopping — fail fast if the name is bogus.
        BlockType blockType;
        try {
            blockType = BlockType.fromString(blockName);
        } catch (Throwable t) {
            return "{\"error\":\"BlockType.fromString failed for '" + escapeJson(blockName)
                    + "': " + escapeJson(t.getMessage()) + "\"}";
        }
        if (blockType == null || blockType.isUnknown()) {
            return "{\"error\":\"unknown block id '" + escapeJson(blockName) + "'\"}";
        }

        // Compute the placement coordinates BEFORE the world hop. Pure math; deterministic.
        // playerPos is unknown at this point, so we just compute offsets relative to anchor.
        List<int[]> relativeCoords = planShape(shape, dx, dy, dz, length, width, height, axis);
        if (relativeCoords.isEmpty()) {
            return "{\"error\":\"unknown shape '" + escapeJson(shape) + "'\"}";
        }
        if (relativeCoords.size() > MAX_BLOCKS_PER_CALL) {
            return "{\"error\":\"shape would place " + relativeCoords.size() + " blocks; cap is "
                    + MAX_BLOCKS_PER_CALL + ". Split into multiple calls or use a prefab.\"}";
        }

        World world = context.world();
        Store<EntityStore> store = context.store();
        final String finalShape = shape;
        final String finalAxis = axis;
        final String finalBlockName = blockName;
        final BlockType finalBlockType = blockType;
        final BlockAnchor explicitBlockAnchor = explicitAnchor
                ? new BlockAnchor("absolute", xArg, yArg, zArg)
                : null;

        CompletableFuture<String> result = new CompletableFuture<>();
        world.execute(() -> {
            try {
                result.complete(placeOnWorldThread(playerEntity, store, world,
                        finalBlockName, finalBlockType, finalShape, finalAxis,
                        explicitBlockAnchor, relativeCoords));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });

        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_blocks] world-hop failed", t);
            return "{\"error\":\"world-thread hop failed: " + escapeJson(String.valueOf(t.getMessage())) + "\"}";
        }
    }

    /** Runs on the world thread. Reads player pos, computes absolute coords, writes blocks. */
    @Nonnull
    private String placeOnWorldThread(@Nonnull Ref<EntityStore> playerEntity,
                                      @Nonnull Store<EntityStore> store,
                                      @Nonnull World world,
                                      @Nonnull String blockName,
                                      @Nonnull BlockType blockType,
                                      @Nonnull String shape,
                                      @Nonnull String axis,
                                      BlockAnchor explicitBlockAnchor,
                                      @Nonnull List<int[]> relativeCoords) {
        TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
        if (transform == null) {
            return "{\"error\":\"player has no TransformComponent — cannot determine position\"}";
        }
        Vector3d pos = transform.getPosition();
        int px = (int) Math.floor(pos.x);
        int py = (int) Math.floor(pos.y);
        int pz = (int) Math.floor(pos.z);
        BlockAnchor anchor = explicitBlockAnchor != null
                ? explicitBlockAnchor
                : new BlockAnchor("player_relative", px, py, pz);

        // BlockType.fromString gave us the type; we still need the int id for setBlock's
        // 4th arg. The static helper resolves String key → int (or UNKNOWN_ID on miss).
        int blockId;
        try {
            blockId = BlockType.getBlockIdOrUnknown(blockName, "place_blocks tool", new Object[0]);
        } catch (Throwable t) {
            return "{\"error\":\"BlockType.getBlockIdOrUnknown failed for '" + escapeJson(blockName)
                    + "': " + escapeJson(t.getMessage()) + "\"}";
        }
        if (blockId == BlockType.UNKNOWN_ID) {
            return "{\"error\":\"block id resolves to UNKNOWN for '" + escapeJson(blockName) + "'\"}";
        }

        // Snapshot the bounding box of the intended targets BEFORE writing, so this placement
        // is journaled and selectively removable just like a prefab. The box is dense even if
        // the shape is sparse within it — restoring untouched cells is a harmless no-op.
        int sMinX = Integer.MAX_VALUE, sMinY = Integer.MAX_VALUE, sMinZ = Integer.MAX_VALUE;
        int sMaxX = Integer.MIN_VALUE, sMaxY = Integer.MIN_VALUE, sMaxZ = Integer.MIN_VALUE;
        for (int[] rel : relativeCoords) {
            int wy = anchor.worldY(rel[1]);
            if (wy < 0 || wy > 255) continue;
            int wx = anchor.worldX(rel[0]), wz = anchor.worldZ(rel[2]);
            if (wx < sMinX) sMinX = wx; if (wx > sMaxX) sMaxX = wx;
            if (wy < sMinY) sMinY = wy; if (wy > sMaxY) sMaxY = wy;
            if (wz < sMinZ) sMinZ = wz; if (wz > sMaxZ) sMaxZ = wz;
        }
        int snapMinX = anchor.baseX(), snapMinY = anchor.baseY(), snapMinZ = anchor.baseZ();
        int snapDimX = 0, snapDimY = 0, snapDimZ = 0;
        int[] snapshot = null;
        if (sMinX <= sMaxX) {
            snapMinX = sMinX; snapMinY = sMinY; snapMinZ = sMinZ;
            snapDimX = sMaxX - sMinX + 1; snapDimY = sMaxY - sMinY + 1; snapDimZ = sMaxZ - sMinZ + 1;
            int volume = snapDimX * snapDimY * snapDimZ;
            if (volume > 0 && volume <= PlacementJournal.MAX_SNAPSHOT_VOLUME) {
                snapshot = BlockSnapshots.capture(world, snapMinX, snapMinY, snapMinZ,
                        snapDimX, snapDimY, snapDimZ);
            }
        }

        long t0 = System.nanoTime();
        int placed = 0;
        int failed = 0;
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

        for (int[] rel : relativeCoords) {
            int wx = anchor.worldX(rel[0]);
            int wy = anchor.worldY(rel[1]);
            int wz = anchor.worldZ(rel[2]);
            if (wy < 0 || wy > 255) {
                failed++;
                continue;
            }
            long chunkKey = ChunkUtil.indexChunkFromBlock(wx, wz);
            WorldChunk chunk = world.getChunkIfLoaded(chunkKey);
            if (chunk == null) {
                failed++;
                continue;
            }
            int lx = wx & 31;
            int lz = wz & 31;
            try {
                chunk.setBlock(lx, wy, lz, blockId, blockType, 0, 0, 0);
                chunk.markNeedsSaving();
                placed++;
                if (wx < minX) minX = wx; if (wx > maxX) maxX = wx;
                if (wy < minY) minY = wy; if (wy > maxY) maxY = wy;
                if (wz < minZ) minZ = wz; if (wz > maxZ) maxZ = wz;
            } catch (Throwable t) {
                LOG.log(Level.FINE, "[place_blocks] setBlock failed at " + wx + "," + wy + "," + wz, t);
                failed++;
            }
        }

        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;

        // Audit log every call — write tool, useful trail.
        PlayerRef playerRef = store.getComponent(playerEntity, PlayerRef.getComponentType());
        String who = (playerRef != null) ? playerRef.getUsername() : "<unknown>";
        LOG.info("[place_blocks] by=" + who + " block=" + blockName + " shape=" + shape
                + " axis=" + axis
                + " anchor_mode=" + anchor.mode()
                + " anchor=(" + anchor.baseX() + "," + anchor.baseY() + "," + anchor.baseZ() + ")"
                + " placed=" + placed + " failed=" + failed
                + " from=(" + (placed > 0 ? minX + "," + minY + "," + minZ : "none") + ")"
                + " to=(" + (placed > 0 ? maxX + "," + maxY + "," + maxZ : "none") + ")"
                + " elapsed=" + elapsedMs + "ms");

        if (placed == 0) {
            return "{\"error\":\"no blocks placed (all " + failed
                    + " targets were unloaded chunks or out of bounds)\"}";
        }

        // Record in the per-player journal so list_placements / undo_last_placement /
        // remove_placement can find this build. Snapshot (if captured above) was taken pre-write.
        long journalId = 0L;
        try {
            java.util.UUID uuid = (playerRef != null) ? playerRef.getUuid() : null;
            if (uuid != null) {
                String label = blockName + " " + shape + (placed > 1 ? " ×" + placed : "");
                journalId = journal.append(uuid, "blocks", label,
                        snapMinX, snapMinY, snapMinZ,
                        new int[]{ snapDimX, snapDimY, snapDimZ },
                        snapMinX, snapMinY, snapMinZ,
                        snapDimX, snapDimY, snapDimZ,
                        snapshot);
            }
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_blocks] journal append failed (non-fatal)", t);
        }

        StringBuilder b = new StringBuilder(192);
        b.append("{\"placed\":").append(placed);
        b.append(",\"block\":\"").append(escapeJson(blockName)).append('"');
        b.append(",\"shape\":\"").append(escapeJson(shape)).append('"');
        b.append(",\"anchor_mode\":\"").append(anchor.mode()).append('"');
        b.append(",\"anchor\":[").append(anchor.baseX()).append(',').append(anchor.baseY()).append(',').append(anchor.baseZ()).append(']');
        b.append(",\"origin\":[").append(minX).append(',').append(minY).append(',').append(minZ).append(']');
        b.append(",\"end\":[").append(maxX).append(',').append(maxY).append(',').append(maxZ).append(']');
        if (failed > 0) b.append(",\"failed\":").append(failed);
        if (journalId > 0) b.append(",\"journal_id\":").append(journalId);
        b.append(",\"restorable\":").append(snapshot != null);
        b.append('}');
        return b.toString();
    }

    /** Resolves shape-relative coordinates into world coordinates. */
    private record BlockAnchor(@Nonnull String mode, int baseX, int baseY, int baseZ) {
        int worldX(int dx) { return baseX + dx; }
        int worldY(int dy) { return baseY + dy; }
        int worldZ(int dz) { return baseZ + dz; }
    }

    /** Pure math: list of (rx, ry, rz) offsets relative to the resolved anchor. */
    @Nonnull
    private static List<int[]> planShape(@Nonnull String shape,
                                         int dx, int dy, int dz,
                                         int length, int width, int height,
                                         @Nonnull String axis) {
        List<int[]> coords = new ArrayList<>();
        switch (shape) {
            case "single" -> coords.add(new int[]{dx, dy, dz});
            case "row" -> {
                // length blocks marching along axis from anchor.
                for (int i = 0; i < length; i++) {
                    if ("x".equals(axis)) coords.add(new int[]{dx + i, dy, dz});
                    else                  coords.add(new int[]{dx, dy, dz + i});
                }
            }
            case "column" -> {
                for (int i = 0; i < length; i++) {
                    coords.add(new int[]{dx, dy + i, dz});
                }
            }
            case "wall" -> {
                // length along axis × height along +y.
                for (int i = 0; i < length; i++) {
                    for (int j = 0; j < height; j++) {
                        if ("x".equals(axis)) coords.add(new int[]{dx + i, dy + j, dz});
                        else                  coords.add(new int[]{dx, dy + j, dz + i});
                    }
                }
                // Width support: if width>1, extrude perpendicular to axis at ground level.
                // We treat width as "thickness" of the wall — same length×height face, stacked
                // width times in the direction PERPENDICULAR to axis at y=dy.
                if (width > 1) {
                    int perpW = width - 1;
                    List<int[]> extras = new ArrayList<>();
                    for (int[] c : coords) {
                        for (int k = 1; k <= perpW; k++) {
                            if ("x".equals(axis)) extras.add(new int[]{c[0], c[1], c[2] + k});
                            else                  extras.add(new int[]{c[0] + k, c[1], c[2]});
                        }
                    }
                    coords.addAll(extras);
                }
            }
            default -> { /* unknown shape — return empty so caller errors. */ }
        }
        return coords;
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

    private static Integer optionalInt(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (v == null) return null;
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    @Nonnull
    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key, String fallback) {
        Object v = args.get(key);
        if (v instanceof String s) return s;
        return fallback == null ? "" : fallback;
    }

    @Nonnull
    private static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
