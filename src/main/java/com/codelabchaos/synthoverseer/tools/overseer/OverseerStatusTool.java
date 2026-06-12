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

/** Returns the current per-player Overseer avatar position. */
public final class OverseerStatusTool implements Tool {

    public static final String NAME = "overseer_status";

    private static final String DESCRIPTION =
            "Report the current Overseer avatar position. query_surroundings updates "
                    + "this position to its scan centre; move_overseer moves it explicitly.";
    private static final String SCHEMA = "{\"type\":\"object\",\"properties\":{},\"required\":[]}";

    private final OverseerAvatarState state;

    public OverseerStatusTool(@Nonnull OverseerAvatarState state) {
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
        UUID playerUuid = resolvePlayerUuid(context);
        OverseerAvatarState.Entry e = state.get(playerUuid);
        if (e == null) return "{\"ok\":true,\"has_position\":false}";
        Vector3d p = e.position();
        return "{\"ok\":true,\"has_position\":true,\"position\":["
                + fmt(p.x) + ',' + fmt(p.y) + ',' + fmt(p.z) + "],"
                + "\"visible\":" + e.visible() + ","
                + "\"source\":\"" + escape(e.source()) + "\","
                + "\"updated_at\":\"" + e.updatedAt() + "\","
                + "\"fox_visible\":" + (e.visible() && e.foxRef() != null && e.foxRef().isValid()) + "}";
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

    @Nonnull
    private static String escape(@Nonnull String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
