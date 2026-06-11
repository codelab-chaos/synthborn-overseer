package com.codelabchaos.synthoverseer.tools.mob;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.server.core.entity.Entity;
import com.hypixel.hytale.server.core.entity.EntityUtils;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public final class MoveMobTool implements Tool {

    public static final String NAME = "move_mob";

    private static final String DESCRIPTION =
            "Move a tracked Overseer-spawned mob to x/y/z. This is a debug teleport, not native pathfinding.";
    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"id\":{\"type\":\"integer\",\"description\":\"Tracked mob id.\"},"
                    + "\"x\":{\"type\":\"number\"},\"y\":{\"type\":\"number\"},\"z\":{\"type\":\"number\"}"
                    + "},\"required\":[\"id\",\"x\",\"y\",\"z\"]}";

    private final MobSpawnRegistry registry;

    public MoveMobTool(@Nonnull MobSpawnRegistry registry) {
        this.registry = registry;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        long id = MobToolSupport.intArg(args.get("id"), -1, -1, Integer.MAX_VALUE);
        Double x = MobToolSupport.number(args.get("x"));
        Double y = MobToolSupport.number(args.get("y"));
        Double z = MobToolSupport.number(args.get("z"));
        if (x == null || y == null || z == null) return "{\"error\":\"missing x/y/z\"}";
        Vector3d pos = new Vector3d(x, y, z);
        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> result.complete(moveOnWorldThread(context, id, pos)));
        return result.get(5, TimeUnit.SECONDS);
    }

    @Nonnull
    private String moveOnWorldThread(@Nonnull ToolCallContext context, long id, @Nonnull Vector3d pos) {
        MobSpawnRegistry.Entry e = registry.get(id);
        if (e == null) return "{\"ok\":false,\"error\":\"no tracked mob with id " + id + "\"}";
        if (!e.ref().isValid()) {
            registry.remove(id);
            return "{\"ok\":false,\"id\":" + id + ",\"error\":\"entity is no longer valid\"}";
        }
        Entity entity = EntityUtils.getEntity(e.ref(), context.store());
        if (entity == null) return "{\"ok\":false,\"id\":" + id + ",\"error\":\"entity component not found\"}";
        entity.moveTo(e.ref(), pos.x, pos.y, pos.z, context.store());
        return "{\"ok\":true,\"id\":" + id + ",\"position\":["
                + fmt(pos.x) + ',' + fmt(pos.y) + ',' + fmt(pos.z) + "]}";
    }

    private static String fmt(double d) {
        return String.format(java.util.Locale.ROOT, "%.2f", d);
    }
}
