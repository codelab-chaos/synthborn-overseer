package com.codelabchaos.synthoverseer.tools.overseer;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.surroundings.SurroundingsTool;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Moves the conceptual Overseer avatar and normally runs sonar from the new location. */
public final class MoveOverseerTool implements Tool {

    public static final String NAME = "move_overseer";

    private static final String DESCRIPTION =
            "Move the Overseer's avatar to a world position, then query surroundings "
                    + "from that position by default. Use dx/dy/dz for relative movement from the "
                    + "current Overseer position; use x/y/z for absolute movement. Returns the "
                    + "new position and, unless scan_after=false, the query_surroundings result.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"x\":{\"type\":\"number\",\"description\":\"Absolute world X. If x/y/z are all supplied, they win over dx/dy/dz.\"},"
                    + "\"y\":{\"type\":\"number\",\"description\":\"Absolute world Y.\"},"
                    + "\"z\":{\"type\":\"number\",\"description\":\"Absolute world Z.\"},"
                    + "\"dx\":{\"type\":\"number\",\"description\":\"Relative X move from current Overseer position, or player if unset.\"},"
                    + "\"dy\":{\"type\":\"number\",\"description\":\"Relative Y move; default 0 for relative moves.\"},"
                    + "\"dz\":{\"type\":\"number\",\"description\":\"Relative Z move.\"},"
                    + "\"radius\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":128,\"description\":\"query_surroundings radius when scan_after is true; default uses query_surroundings default.\"},"
                    + "\"camera_distance\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":32,\"description\":\"Forward camera ray distance for query_surroundings.\"},"
                    + "\"scan_after\":{\"type\":\"boolean\",\"description\":\"Default true. If false, only move the avatar.\"}"
                    + "},\"required\":[]}";

    private final OverseerAvatarState state;
    private final SurroundingsTool surroundings;

    public MoveOverseerTool(@Nonnull OverseerAvatarState state, @Nonnull SurroundingsTool surroundings) {
        this.state = state;
        this.surroundings = surroundings;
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
        boolean scanAfter = boolArg(args.get("scan_after"), true);
        Vector3d target = resolveTarget(context, args);
        if (target == null) {
            return "{\"ok\":false,\"error\":\"Need x/y/z, dx/dy/dz, an existing Overseer position, or a player position.\"}";
        }

        UUID playerUuid = resolvePlayerUuidOnWorldThread(context);
        if (playerUuid == null) return "{\"ok\":false,\"error\":\"no player context\"}";

        CompletableFuture<Void> moved = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                state.updateOnWorldThread(context, playerUuid, target, NAME);
                moved.complete(null);
            } catch (Throwable t) {
                moved.completeExceptionally(t);
            }
        });
        moved.get(5, TimeUnit.SECONDS);

        String movedJson = "\"moved_to\":[" + fmt(target.x) + ',' + fmt(target.y) + ',' + fmt(target.z) + "]";
        if (!scanAfter) {
            return "{\"ok\":true," + movedJson + ",\"scan_after\":false}";
        }

        Map<String, Object> scanArgs = new LinkedHashMap<>();
        scanArgs.put("center_x", (int) Math.floor(target.x));
        scanArgs.put("center_y", (int) Math.floor(target.y));
        scanArgs.put("center_z", (int) Math.floor(target.z));
        if (args.containsKey("radius")) scanArgs.put("radius", args.get("radius"));
        if (args.containsKey("camera_distance")) scanArgs.put("camera_distance", args.get("camera_distance"));
        String scan = surroundings.execute(context, scanArgs);
        return "{\"ok\":true," + movedJson + ",\"scan_after\":true,\"surroundings\":" + scan + "}";
    }

    @javax.annotation.Nullable
    private Vector3d resolveTarget(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        Double x = number(args.get("x"));
        Double y = number(args.get("y"));
        Double z = number(args.get("z"));
        if (x != null && y != null && z != null) return new Vector3d(x, y, z);

        Double dx = number(args.get("dx"));
        Double dy = number(args.get("dy"));
        Double dz = number(args.get("dz"));
        if (dx == null && dy == null && dz == null) return null;

        UUID playerUuid = resolvePlayerUuidOnWorldThread(context);
        OverseerAvatarState.Entry current = state.get(playerUuid);
        Vector3d base = current == null ? resolvePlayerPositionOnWorldThread(context) : new Vector3d(current.position());
        if (base == null) return null;
        return new Vector3d(
                base.x + (dx == null ? 0.0 : dx),
                base.y + (dy == null ? 0.0 : dy),
                base.z + (dz == null ? 0.0 : dz));
    }

    @javax.annotation.Nullable
    private static UUID resolvePlayerUuidOnWorldThread(@Nonnull ToolCallContext context) throws Exception {
        CompletableFuture<UUID> f = new CompletableFuture<>();
        context.world().execute(() -> f.complete(OverseerAvatarState.playerUuid(context)));
        return f.get(5, TimeUnit.SECONDS);
    }

    @javax.annotation.Nullable
    private static Vector3d resolvePlayerPositionOnWorldThread(@Nonnull ToolCallContext context) throws Exception {
        CompletableFuture<Vector3d> f = new CompletableFuture<>();
        context.world().execute(() -> f.complete(OverseerAvatarState.playerPosition(context)));
        return f.get(5, TimeUnit.SECONDS);
    }

    @javax.annotation.Nullable
    private static Double number(Object v) {
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof String s && !s.isBlank()) {
            try { return Double.parseDouble(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    private static boolean boolArg(Object v, boolean def) {
        if (v instanceof Boolean b) return b;
        if (v instanceof String s && !s.isBlank()) return Boolean.parseBoolean(s.trim());
        return def;
    }

    private static String fmt(double d) {
        return String.format(java.util.Locale.ROOT, "%.2f", d);
    }
}
