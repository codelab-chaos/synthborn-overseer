package com.codelabchaos.synthoverseer.tools.overseer;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Shows or hides the Overseer's in-world fox while keeping its logical position. */
public final class SetOverseerVisibilityTool implements Tool {

    public static final String NAME = "set_overseer_visibility";

    private static final String DESCRIPTION =
            "Set whether the Overseer's in-world avatar is visible, only when the player "
                    + "explicitly asks to show or hide it. Hidden mode keeps the "
                    + "logical Overseer position and movement/query behavior, but removes the "
                    + "fox. Visible mode restores it at the current position.";
    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{\"visible\":{\"type\":\"boolean\","
                    + "\"description\":\"true to show the avatar, false to hide it.\"}},"
                    + "\"required\":[\"visible\"]}";

    private final OverseerAvatarState state;

    public SetOverseerVisibilityTool(@Nonnull OverseerAvatarState state) {
        this.state = state;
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
        if (!args.containsKey("visible")) return "{\"ok\":false,\"error\":\"missing visible\"}";
        boolean visible = boolArg(args.get("visible"));
        UUID playerUuid = resolvePlayerUuid(context);
        if (playerUuid == null) return "{\"ok\":false,\"error\":\"no player context\"}";

        CompletableFuture<OverseerAvatarState.Entry> f = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                f.complete(state.setVisibleOnWorldThread(context, playerUuid, visible));
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        OverseerAvatarState.Entry e = f.get(5, TimeUnit.SECONDS);
        Vector3d p = e.position();
        return "{\"ok\":true,\"visible\":" + e.visible()
                + ",\"position\":[" + fmt(p.x) + ',' + fmt(p.y) + ',' + fmt(p.z) + "]"
                + ",\"fox_visible\":" + (e.visible() && e.foxRef() != null && e.foxRef().isValid()) + "}";
    }

    private static boolean boolArg(Object v) {
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s.trim());
        return false;
    }

    @javax.annotation.Nullable
    private static UUID resolvePlayerUuid(@Nonnull ToolCallContext context) throws Exception {
        CompletableFuture<UUID> f = new CompletableFuture<>();
        context.world().execute(() -> f.complete(OverseerAvatarState.playerUuid(context)));
        return f.get(5, TimeUnit.SECONDS);
    }

    private static String fmt(double d) {
        return String.format(java.util.Locale.ROOT, "%.2f", d);
    }
}
