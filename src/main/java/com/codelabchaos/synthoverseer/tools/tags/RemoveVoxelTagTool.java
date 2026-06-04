package com.codelabchaos.synthoverseer.tools.tags;

import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Removes persisted voxel tags and current-session holograms. */
public final class RemoveVoxelTagTool implements Tool {

    public static final String NAME = "remove_voxel_tag";
    private static final long WORLD_HOP_TIMEOUT_MS = 5_000L;

    private static final String DESCRIPTION =
            "Remove a persisted Overseer voxel tag by id or exact coordinate. Also removes the "
                    + "floating hologram if it was created during this server session. Marker blocks "
                    + "are left in-world; replace or undo them with normal build tools if needed.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"id\":{\"type\":\"integer\",\"description\":\"Voxel tag id from list_voxel_tags or set_voxel_tag.\"},"
                    + "\"x\":{\"type\":\"integer\",\"description\":\"Exact voxel x when removing by coordinate.\"},"
                    + "\"y\":{\"type\":\"integer\",\"description\":\"Exact voxel y when removing by coordinate.\"},"
                    + "\"z\":{\"type\":\"integer\",\"description\":\"Exact voxel z when removing by coordinate.\"}"
                    + "}}";

    private final VoxelTagStore store;
    private final VoxelTagHologramRegistry holograms;

    public RemoveVoxelTagTool(@Nonnull VoxelTagStore store,
                              @Nonnull VoxelTagHologramRegistry holograms) {
        this.store = store;
        this.holograms = holograms;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        Long id = longArg(args, "id", null);
        boolean hasCoords = hasNumber(args, "x") && hasNumber(args, "y") && hasNumber(args, "z");
        int x = intArg(args, "x", 0);
        int y = intArg(args, "y", 0);
        int z = intArg(args, "z", 0);
        if (id == null && !hasCoords) {
            return "{\"error\":\"provide id or exact x/y/z\"}";
        }

        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                VoxelTagStore.Entry removed = id != null
                        ? store.removeById(id)
                        : store.removeAt(context.world().getName(), x, y, z);
                if (removed == null) {
                    result.complete("{\"ok\":false,\"removed\":false,\"error\":\"tag not found\"}");
                    return;
                }
                boolean hologramRemoved = false;
                Ref<EntityStore> ref = holograms.remove(removed.id());
                if (ref != null) {
                    try {
                        context.store().removeEntity(ref, RemoveReason.REMOVE);
                        hologramRemoved = true;
                    } catch (Throwable ignored) {
                        hologramRemoved = false;
                    }
                }
                StringBuilder b = new StringBuilder(192);
                b.append("{\"ok\":true,\"removed\":true");
                b.append(",\"id\":").append(removed.id());
                b.append(",\"world\":\"").append(q(removed.world())).append('"');
                b.append(",\"voxel\":[").append(removed.x()).append(',').append(removed.y()).append(',').append(removed.z()).append(']');
                b.append(",\"text\":\"").append(q(removed.text())).append('"');
                b.append(",\"hologram_removed\":").append(hologramRemoved);
                b.append(",\"marker_removed\":false");
                b.append('}');
                result.complete(b.toString());
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    private static boolean hasNumber(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object value = args.get(key);
        return value instanceof Number || value instanceof String;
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

    @Nullable
    private static Long longArg(@Nonnull Map<String, Object> args, @Nonnull String key, @Nullable Long fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    @Nonnull
    private static String q(@Nullable String value) {
        return Json.escape(value == null ? "" : value);
    }
}
