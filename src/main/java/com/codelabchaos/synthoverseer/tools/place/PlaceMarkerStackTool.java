package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.ground.GazeRaycast;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Places a small colored marker stack at a gaze/ground resolved position. Intended as the
 * primitive backing survey nets, build previews, and Lua marker scripts.
 */
public final class PlaceMarkerStackTool implements Tool {

    public static final String NAME = "place_marker_stack";

    private static final long WORLD_HOP_TIMEOUT_MS = 5_000L;
    private static final int MAX_HEIGHT = 8;
    private static final int MAX_LOOK_DISTANCE = 160;
    private static final String DEFAULT_BLOCK = "Build_Lightsource_Cyan";

    private static final String DESCRIPTION =
            "Place a small glowing marker stack at the player's look target or exact coordinates. "
                    + "Use this for planning nets and build previews. mode=look raycasts from the "
                    + "player camera; mode=absolute uses x/y/z. snap_to_ground places the stack "
                    + "on the top solid voxel for x,z. The placement is journaled, so "
                    + "undo_last_placement can remove it.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"mode\":{\"type\":\"string\",\"enum\":[\"look\",\"absolute\"],\"description\":\"Default look.\"},"
                    + "\"x\":{\"type\":\"integer\",\"description\":\"Absolute x for mode=absolute.\"},"
                    + "\"y\":{\"type\":\"integer\",\"description\":\"Absolute y for mode=absolute when snap_to_ground=false.\"},"
                    + "\"z\":{\"type\":\"integer\",\"description\":\"Absolute z for mode=absolute.\"},"
                    + "\"block\":{\"type\":\"string\",\"description\":\"Marker block id. Default Build_Lightsource_Cyan.\"},"
                    + "\"height\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":8,\"description\":\"Vertical marker stack height. Default 3.\"},"
                    + "\"snap_to_ground\":{\"type\":\"boolean\",\"description\":\"Resolve top solid voxel at x,z and place above it. Default true.\"},"
                    + "\"max_distance\":{\"type\":\"integer\",\"description\":\"Look ray max distance. Default 96, max 160.\"},"
                    + "\"label\":{\"type\":\"string\",\"description\":\"Optional journal label.\"}"
                    + "}}";

    private final PlacementJournal journal;
    private final BlockNameRegistry names = new BlockNameRegistry();

    public PlaceMarkerStackTool(@Nonnull PlacementJournal journal) {
        this.journal = journal;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return "{\"error\":\"place_marker_stack requires an in-game player context\"}";
        }

        String mode = stringArg(args, "mode", "look").toLowerCase();
        String block = stringArg(args, "block", DEFAULT_BLOCK);
        int height = Math.max(1, Math.min(MAX_HEIGHT, intArg(args, "height", 3)));
        boolean snapToGround = boolArg(args, "snap_to_ground", true);
        int maxDistance = Math.max(1, Math.min(MAX_LOOK_DISTANCE, intArg(args, "max_distance", 96)));
        String label = stringArg(args, "label", "marker");

        CompletableFuture<String> f = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                f.complete(placeOnWorldThread(context, playerEntity, mode, args, block, height,
                        snapToGround, maxDistance, label));
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return f.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    @Nonnull
    private String placeOnWorldThread(@Nonnull ToolCallContext context,
                                      @Nonnull Ref<EntityStore> playerEntity,
                                      @Nonnull String mode,
                                      @Nonnull Map<String, Object> args,
                                      @Nonnull String block,
                                      int height,
                                      boolean snapToGround,
                                      int maxDistance,
                                      @Nonnull String label) {
        BlockType blockType = BlockType.fromString(block);
        int rawId = BlockType.getBlockIdOrUnknown(block, "place_marker_stack", new Object[0]);
        if (blockType == null || blockType.isUnknown() || rawId == BlockType.UNKNOWN_ID) {
            return "{\"error\":\"unknown marker block '" + escape(block) + "'\"}";
        }

        Coord coord;
        if ("absolute".equals(mode)) {
            Integer x = optionalInt(args, "x");
            Integer z = optionalInt(args, "z");
            Integer y = optionalInt(args, "y");
            if (x == null || z == null || (!snapToGround && y == null)) {
                return "{\"error\":\"mode=absolute requires x,z and y unless snap_to_ground=true\"}";
            }
            coord = new Coord(x, y == null ? 0 : y, z);
        } else {
            coord = lookCoord(context, playerEntity, maxDistance);
            if (coord == null) return "{\"error\":\"look ray did not hit loaded ground\"}";
        }

        int baseY = snapToGround ? groundY(context, coord.x(), coord.z()) + 1 : coord.y();
        if (baseY <= 0 || baseY + height - 1 > 255) {
            return "{\"error\":\"marker y out of bounds after ground resolution\"}";
        }

        int[] snapshot = BlockSnapshots.capture(context.world(), coord.x(), baseY, coord.z(), 1, height, 1);
        int placed = 0;
        for (int dy = 0; dy < height; dy++) {
            WorldChunk chunk = context.world().getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(coord.x(), coord.z()));
            if (chunk == null) return "{\"error\":\"target chunk unloaded\"}";
            chunk.setBlock(coord.x() & 31, baseY + dy, coord.z() & 31, rawId, blockType, 0, 0, 0);
            chunk.markNeedsSaving();
            placed++;
        }

        PlayerRef player = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
        UUID uuid = player == null ? null : player.getUuid();
        long journalId = 0L;
        if (uuid != null) {
            journalId = journal.append(uuid, "marker_stack", label + " " + block,
                    coord.x(), baseY, coord.z(), new int[]{1, height, 1},
                    coord.x(), baseY, coord.z(), 1, height, 1, snapshot);
        }

        return "{\"ok\":true,\"x\":" + coord.x() + ",\"y\":" + baseY + ",\"z\":" + coord.z()
                + ",\"height\":" + height + ",\"block\":\"" + escape(block) + "\",\"placed\":" + placed
                + (journalId > 0 ? ",\"journal_id\":" + journalId : "")
                + ",\"undo\":\"undo_last_placement\"}";
    }

    private Coord lookCoord(@Nonnull ToolCallContext context,
                            @Nonnull Ref<EntityStore> playerEntity,
                            int maxDistance) {
        PlayerRef playerRef = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
        TransformComponent transform = context.store().getComponent(playerEntity, TransformComponent.getComponentType());
        if (playerRef == null || transform == null || transform.getPosition() == null) return null;
        var look = context.plugin().playerLookTracker().snapshot(playerRef, transform.getRotation());
        Rotation3f rotation = look == null ? null : look.rotation();
        if (rotation == null) return null;
        Vector3d pos = transform.getPosition();
        Vector3d eye = new Vector3d(pos.x, pos.y + 1.6D, pos.z);
        GazeRaycast.Hit hit = GazeRaycast.firstHit(context.world(), eye, rotation, maxDistance, names);
        if (hit == null || hit.y() < 0 || hit.y() > 255) return null;
        return new Coord(hit.x(), hit.y() + 1, hit.z());
    }

    private int groundY(@Nonnull ToolCallContext context, int x, int z) {
        WorldChunk chunk = context.world().getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(x, z));
        if (chunk == null) return -1;
        int lx = x & 31;
        int lz = z & 31;
        for (int y = 255; y >= 0; y--) {
            int id = chunk.getBlock(lx, y, lz);
            if (id != BlockType.EMPTY_ID) return y;
        }
        return -1;
    }

    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key, @Nonnull String fallback) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s.trim() : fallback;
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Integer v = optionalInt(args, key);
        return v == null ? fallback : v;
    }

    private static Integer optionalInt(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private static boolean boolArg(@Nonnull Map<String, Object> args, @Nonnull String key, boolean fallback) {
        Object v = args.get(key);
        return v instanceof Boolean b ? b : fallback;
    }

    private static String escape(@Nonnull String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private record Coord(int x, int y, int z) {}
}
