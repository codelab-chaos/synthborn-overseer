package com.codelabchaos.synthoverseer.tools.tags;

import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Lists persistent voxel tags, optionally filtered around the player. */
public final class ListVoxelTagsTool implements Tool {

    public static final String NAME = "list_voxel_tags";
    private static final long WORLD_HOP_TIMEOUT_MS = 5_000L;

    private static final String DESCRIPTION =
            "List Overseer voxel tags in the current world. Use this to inspect signpost labels, "
                    + "creator annotations, warnings, and work notes before editing or removing them.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"near_player\":{\"type\":\"boolean\",\"description\":\"Filter around the current player. Default true when player context exists.\"},"
                    + "\"radius\":{\"type\":\"integer\",\"minimum\":1,\"description\":\"Radius for near_player filter. Default 64.\"},"
                    + "\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":200,\"description\":\"Max entries. Default 25.\"},"
                    + "\"kind\":{\"type\":\"string\",\"description\":\"Optional kind/category filter.\"}"
                    + "}}";

    private final VoxelTagStore store;

    public ListVoxelTagsTool(@Nonnull VoxelTagStore store) {
        this.store = store;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        boolean nearPlayer = boolArg(args, "near_player", context.playerEntity() != null);
        int radius = Math.max(1, intArg(args, "radius", 64));
        int limit = Math.max(1, Math.min(200, intArg(args, "limit", 25)));
        String kind = stringArg(args, "kind", null);

        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                int[] center = null;
                Ref<EntityStore> playerEntity = context.playerEntity();
                Store<EntityStore> entityStore = context.store();
                if (nearPlayer && playerEntity != null) {
                    TransformComponent transform = entityStore.getComponent(playerEntity, TransformComponent.getComponentType());
                    if (transform != null) {
                        Vector3d p = transform.getPosition();
                        center = new int[]{(int) Math.floor(p.x), (int) Math.floor(p.y), (int) Math.floor(p.z)};
                    }
                }
                result.complete(render(store.list(context.world().getName(), kind, center, radius, limit),
                        context.world().getName(), center, radius));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    @Nonnull
    private static String render(@Nonnull List<VoxelTagStore.Entry> entries,
                                 @Nonnull String world,
                                 @Nullable int[] center,
                                 int radius) {
        StringBuilder b = new StringBuilder(128 + entries.size() * 160);
        b.append("{\"world\":\"").append(q(world)).append('"');
        if (center != null) {
            b.append(",\"center\":[").append(center[0]).append(',').append(center[1]).append(',').append(center[2]).append(']');
            b.append(",\"radius\":").append(radius);
        }
        b.append(",\"count\":").append(entries.size()).append(",\"tags\":[");
        for (int i = 0; i < entries.size(); i++) {
            if (i > 0) b.append(',');
            VoxelTagStore.Entry e = entries.get(i);
            b.append('{');
            b.append("\"id\":").append(e.id());
            b.append(",\"voxel\":[").append(e.x()).append(',').append(e.y()).append(',').append(e.z()).append(']');
            b.append(",\"text\":\"").append(q(e.text())).append('"');
            b.append(",\"kind\":\"").append(q(e.kind())).append('"');
            b.append(",\"marker_placed\":").append(e.markerPlaced());
            b.append(",\"hologram_spawned\":").append(e.hologramSpawned());
            if (e.playerName() != null) b.append(",\"by\":\"").append(q(e.playerName())).append('"');
            b.append('}');
        }
        b.append("]}");
        return b.toString();
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static boolean boolArg(@Nonnull Map<String, Object> args, @Nonnull String key, boolean fallback) {
        Object v = args.get(key);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s);
        return fallback;
    }

    @Nullable
    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key, @Nullable String fallback) {
        Object v = args.get(key);
        return v instanceof String s ? s : fallback;
    }

    @Nonnull
    private static String q(@Nullable String value) {
        return Json.escape(value == null ? "" : value);
    }
}
