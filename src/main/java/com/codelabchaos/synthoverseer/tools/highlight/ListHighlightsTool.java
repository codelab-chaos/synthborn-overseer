package com.codelabchaos.synthoverseer.tools.highlight;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@code list_highlights} — read-only snapshot of the calling player's active highlights
 * from {@link HighlightRegistry}. Lets the LLM answer "what did you mark?" / "remind me
 * what's highlighted right now?" and lets {@code clear_highlight} target a specific one by
 * id.
 */
public final class ListHighlightsTool implements Tool {

    private static final Logger LOG = Logger.getLogger(ListHighlightsTool.class.getName());

    public static final String NAME = "list_highlights";

    private static final String DESCRIPTION =
            "List the calling player's active highlights with id, color, bbox, optional "
                    + "label, and seconds until each expires. Returns the full snapshot. "
                    + "Empty list = nothing currently highlighted. Use the ids with "
                    + "clear_highlight to cancel a specific one.";

    private static final String SCHEMA = "{\"type\":\"object\",\"properties\":{},\"required\":[]}";

    private final HighlightRegistry registry;

    public ListHighlightsTool(@Nonnull HighlightRegistry registry) {
        this.registry = registry;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        UUID uuid = resolvePlayerUuid(context);
        if (uuid == null) {
            return "{\"ok\":false,\"error\":\"no player context — list_highlights requires an in-game caller\"}";
        }
        List<HighlightRegistry.Entry> active = registry.snapshot(uuid);

        StringBuilder b = new StringBuilder(64 + active.size() * 96);
        b.append("{\"ok\":true,\"count\":").append(active.size()).append(",\"highlights\":[");
        for (int i = 0; i < active.size(); i++) {
            if (i > 0) b.append(',');
            HighlightRegistry.Entry e = active.get(i);
            b.append("{\"id\":").append(e.id);
            b.append(",\"color\":\"").append(escape(e.colorName)).append('"');
            b.append(",\"bbox\":[").append(e.bbox.minX()).append(',').append(e.bbox.minY())
                    .append(',').append(e.bbox.minZ()).append(',').append(e.bbox.maxX())
                    .append(',').append(e.bbox.maxY()).append(',').append(e.bbox.maxZ()).append(']');
            if (e.label != null) b.append(",\"label\":\"").append(escape(e.label)).append('"');
            b.append(",\"seconds_remaining\":").append(e.secondsRemaining());
            b.append('}');
        }
        b.append("]}");
        return b.toString();
    }

    @Nullable
    private static UUID resolvePlayerUuid(@Nonnull ToolCallContext context) {
        Ref<EntityStore> pe = context.playerEntity();
        if (pe == null) return null;
        try {
            CompletableFuture<UUID> f = new CompletableFuture<>();
            context.world().execute(() -> {
                try {
                    PlayerRef pr = context.store().getComponent(pe, PlayerRef.getComponentType());
                    f.complete(pr == null ? null : pr.getUuid());
                } catch (Throwable t) {
                    f.completeExceptionally(t);
                }
            });
            return f.get(2, TimeUnit.SECONDS);
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[list_highlights] UUID resolve failed", t);
            return null;
        }
    }

    @Nonnull
    private static String escape(@Nonnull String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
