package com.codelabchaos.synthoverseer.tools.mob;

import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.UUID;

final class MobToolSupport {

    private MobToolSupport() {}

    @Nullable
    static PlayerRef player(@Nonnull ToolCallContext context) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null || !playerEntity.isValid()) return null;
        return context.store().getComponent(playerEntity, PlayerRef.getComponentType());
    }

    @Nullable
    static UUID playerUuid(@Nonnull ToolCallContext context) {
        PlayerRef p = player(context);
        return p == null ? null : p.getUuid();
    }

    @Nullable
    static Vector3d positionFromArgsOrPlayer(@Nonnull ToolCallContext context,
                                             @Nonnull Map<String, Object> args,
                                             double defaultForward) {
        Double x = number(args.get("x"));
        Double y = number(args.get("y"));
        Double z = number(args.get("z"));
        if (x != null && y != null && z != null) return new Vector3d(x, y, z);

        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null || !playerEntity.isValid()) return null;
        TransformComponent t = context.store().getComponent(playerEntity, TransformComponent.getComponentType());
        if (t == null || t.getPosition() == null) return null;
        Vector3d p = new Vector3d(t.getPosition());
        return new Vector3d(p.x, p.y, p.z + defaultForward);
    }

    @Nonnull
    static Rotation3f rotationFromArgs(@Nonnull Map<String, Object> args) {
        float yaw = number(args.get("yaw")) == null ? 0.0f : number(args.get("yaw")).floatValue();
        float pitch = number(args.get("pitch")) == null ? 0.0f : number(args.get("pitch")).floatValue();
        return new Rotation3f(yaw, pitch, 0.0f);
    }

    @Nullable
    static Double number(Object v) {
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof String s && !s.isBlank()) {
            try { return Double.parseDouble(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    static int intArg(Object v, int def, int min, int max) {
        Double d = number(v);
        int out = d == null ? def : (int) Math.round(d);
        return Math.max(min, Math.min(max, out));
    }

    @Nonnull
    static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        return v instanceof String s ? s.trim() : "";
    }

    @Nonnull
    static String json(@Nonnull String key, @Nonnull String value) {
        return "\"" + escape(key) + "\":\"" + escape(value) + "\"";
    }

    @Nonnull
    static String escape(@Nullable String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
