package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.highlight.ClearHighlightTool;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

final class PrefabPreviewToolSupport {
    private static final long WORLD_HOP_TIMEOUT_MS = 8_000L;
    static final PrefabPreviewGhostRenderer.Result NO_GHOST =
            new PrefabPreviewGhostRenderer.Result(true, 0, 0, "outline-only preview");

    private PrefabPreviewToolSupport() {}

    @Nullable
    static UUID playerUuid(@Nonnull ToolCallContext context) throws Exception {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) return null;
        CompletableFuture<UUID> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                PlayerRef player = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
                result.complete(player == null ? null : player.getUuid());
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    @Nonnull
    static PrefabPreviewGhostRenderer.Result renderGhost(@Nonnull ToolCallContext context,
                                                         @Nonnull UUID uuid,
                                                         @Nonnull PrefabPreviewStore.Preview preview) throws Exception {
        CompletableFuture<PrefabPreviewGhostRenderer.Result> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                result.complete(context.plugin().prefabPreviewGhostRenderer().render(uuid, context.world(),
                        preview.minX(), preview.minY(), preview.minZ(),
                        preview.maxX(), preview.maxY(), preview.maxZ()));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    @Nonnull
    static PrefabPreviewGhostRenderer.Result clearGhost(@Nonnull ToolCallContext context,
                                                        @Nonnull UUID uuid) throws Exception {
        CompletableFuture<PrefabPreviewGhostRenderer.Result> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                result.complete(context.plugin().prefabPreviewGhostRenderer().clear(uuid, context.world()));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    static void sendDebugOverlay(@Nonnull ToolCallContext context,
                                 @Nonnull PrefabPreviewStore.Preview preview,
                                 boolean valid) throws Exception {
        CompletableFuture<Void> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                PlayerRef player = playerRef(context);
                PrefabPreviewDebugOverlay.sendPreview(player, preview, valid);
                result.complete(null);
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    static void redrawDebugOverlays(@Nonnull ToolCallContext context,
                                    @Nonnull UUID uuid,
                                    @Nullable String activePreviewId,
                                    @Nullable String invalidPreviewId) throws Exception {
        CompletableFuture<Void> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                PlayerRef player = playerRef(context);
                PrefabPreviewDebugOverlay.sendPreviews(player,
                        context.plugin().prefabPreviewStore().all(uuid),
                        activePreviewId,
                        invalidPreviewId);
                result.complete(null);
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    static void clearDebugOverlay(@Nonnull ToolCallContext context) throws Exception {
        CompletableFuture<Void> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                PlayerRef player = playerRef(context);
                PrefabPreviewDebugOverlay.clearFor(player);
                result.complete(null);
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    static void clearHighlight(@Nonnull ToolCallContext context, int highlightId) throws Exception {
        if (highlightId <= 0) return;
        Tool clear = context.plugin().toolRegistry().find(ClearHighlightTool.NAME);
        if (clear == null || !clear.enabled(context.plugin().config())) return;
        Map<String, Object> args = new HashMap<>();
        args.put("id", highlightId);
        clear.execute(context, args);
    }

    @Nullable
    private static PlayerRef playerRef(@Nonnull ToolCallContext context) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null || !playerEntity.isValid()) return null;
        return context.store().getComponent(playerEntity, PlayerRef.getComponentType());
    }

    @Nonnull
    static int[] directionDelta(@Nonnull ToolCallContext context,
                                @Nonnull String direction,
                                int blocks) throws Exception {
        String dir = direction.toLowerCase(java.util.Locale.ROOT);
        int amount = blocks;
        if (amount < 0) {
            amount = -amount;
            dir = opposite(dir);
        }
        return switch (dir) {
            case "up" -> new int[] { 0, amount, 0 };
            case "down" -> new int[] { 0, -amount, 0 };
            case "north" -> new int[] { 0, 0, -amount };
            case "south" -> new int[] { 0, 0, amount };
            case "east" -> new int[] { amount, 0, 0 };
            case "west" -> new int[] { -amount, 0, 0 };
            case "forward" -> scale(horizontalForward(context), amount);
            case "back", "backward" -> scale(horizontalForward(context), -amount);
            case "right" -> scale(horizontalRight(context), amount);
            case "left" -> scale(horizontalRight(context), -amount);
            default -> throw new IllegalArgumentException("unknown direction '" + direction + "'");
        };
    }

    @Nonnull
    static String renderPreviewJson(@Nonnull PrefabPreviewStore.Preview preview,
                                    @Nonnull PrefabPreviewGhostRenderer.Result ghost,
                                    @Nonnull String action) {
        StringBuilder b = new StringBuilder(320);
        b.append("{\"ok\":true");
        b.append(",\"action\":\"").append(escape(action)).append('"');
        b.append(",\"preview_id\":\"").append(escape(preview.previewId())).append('"');
        b.append(",\"prefab_id\":\"").append(escape(preview.prefabId())).append('"');
        b.append(",\"origin\":[").append(preview.originX()).append(',').append(preview.originY()).append(',')
                .append(preview.originZ()).append(']');
        b.append(",\"bbox\":[").append(preview.minX()).append(',').append(preview.minY()).append(',')
                .append(preview.minZ()).append(',').append(preview.maxX()).append(',').append(preview.maxY())
                .append(',').append(preview.maxZ()).append(']');
        b.append(",\"highlight_id\":").append(preview.highlightId());
        b.append(",\"ghost_markers\":").append(ghost.placedOrRestored());
        b.append(",\"ghost_failed\":").append(ghost.failed());
        b.append(",\"message\":\"").append(escape(ghost.message())).append("\"}");
        return b.toString();
    }

    static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    @Nullable
    static PrefabPreviewStore.Preview previewArg(@Nonnull ToolCallContext context,
                                                 @Nonnull UUID uuid,
                                                 @Nonnull Map<String, Object> args) {
        String previewId = optionalString(args, "preview_id");
        return previewId == null
                ? context.plugin().prefabPreviewStore().get(uuid)
                : context.plugin().prefabPreviewStore().get(uuid, previewId);
    }

    @Nullable
    static String previewIdArg(@Nonnull Map<String, Object> args) {
        return optionalString(args, "preview_id");
    }

    @Nullable
    static Integer optionalInt(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    @Nullable
    static String optionalString(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s : null;
    }

    @Nonnull
    static String error(@Nonnull String message) {
        return "{\"ok\":false,\"error\":\"" + escape(message) + "\"}";
    }

    static int intField(Object obj, @Nonnull String key, int fallback) {
        if (!(obj instanceof Map<?, ?> map)) return fallback;
        Object v = map.get(key);
        if (v == null) return fallback;
        return intOf(v);
    }

    @Nonnull
    static String stringField(@Nonnull Map<?, ?> map, @Nonnull String key) {
        Object v = map.get(key);
        if (v instanceof String s) return s;
        throw new IllegalArgumentException("missing " + key);
    }

    @Nonnull
    static Map<String, Object> mapField(@Nonnull Map<?, ?> root, @Nonnull String key) {
        Object v = root.get(key);
        if (!(v instanceof Map<?, ?> map)) throw new IllegalArgumentException("missing " + key);
        Map<String, Object> out = new HashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (e.getKey() instanceof String s) out.put(s, e.getValue());
        }
        return out;
    }

    @Nonnull
    static int[] intArray(Object node, @Nonnull String name) {
        if (!(node instanceof List<?> list) || list.size() != 3) {
            throw new IllegalArgumentException("missing " + name);
        }
        return new int[] { intOf(list.get(0)), intOf(list.get(1)), intOf(list.get(2)) };
    }

    static int intOf(Object v) {
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) return Integer.parseInt(s.trim());
        throw new IllegalArgumentException("expected integer, got " + v);
    }

    @Nonnull
    static String escape(@Nonnull String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    @Nonnull
    private static String opposite(@Nonnull String dir) {
        return switch (dir.toLowerCase(java.util.Locale.ROOT)) {
            case "up" -> "down";
            case "down" -> "up";
            case "north" -> "south";
            case "south" -> "north";
            case "east" -> "west";
            case "west" -> "east";
            case "left" -> "right";
            case "right" -> "left";
            case "forward" -> "back";
            case "back", "backward" -> "forward";
            default -> dir;
        };
    }

    @Nonnull
    private static int[] horizontalForward(@Nonnull ToolCallContext context) throws Exception {
        double yawDeg = playerYaw(context);
        double yawRad = Math.toRadians(yawDeg);
        return dominantCardinal(-Math.sin(yawRad), -Math.cos(yawRad));
    }

    @Nonnull
    private static int[] horizontalRight(@Nonnull ToolCallContext context) throws Exception {
        double yawDeg = playerYaw(context);
        double yawRad = Math.toRadians(yawDeg);
        return dominantCardinal(Math.cos(yawRad), -Math.sin(yawRad));
    }

    private static double playerYaw(@Nonnull ToolCallContext context) throws Exception {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            throw new IllegalArgumentException("relative nudges require a player context");
        }
        CompletableFuture<Double> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                TransformComponent transform = context.store().getComponent(playerEntity, TransformComponent.getComponentType());
                if (transform == null || transform.getRotation() == null) {
                    result.completeExceptionally(new IllegalArgumentException("player has no rotation"));
                } else {
                    result.complete((double) transform.getRotation().yaw());
                }
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    @Nonnull
    private static int[] dominantCardinal(double x, double z) {
        if (Math.abs(x) >= Math.abs(z)) return new int[] { x >= 0 ? 1 : -1, 0, 0 };
        return new int[] { 0, 0, z >= 0 ? 1 : -1 };
    }

    @Nonnull
    private static int[] scale(@Nonnull int[] unit, int amount) {
        return new int[] { unit[0] * amount, unit[1] * amount, unit[2] * amount };
    }
}
