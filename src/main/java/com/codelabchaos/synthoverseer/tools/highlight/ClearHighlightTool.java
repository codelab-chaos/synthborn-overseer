package com.codelabchaos.synthoverseer.tools.highlight;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@code clear_highlight} — cancel an active highlight (by id) or every active highlight
 * (no args). Stops the pulse task immediately rather than waiting for natural expiry.
 */
public final class ClearHighlightTool implements Tool {

    private static final Logger LOG = Logger.getLogger(ClearHighlightTool.class.getName());

    public static final String NAME = "clear_highlight";

    private static final String DESCRIPTION =
            "Cancel an active highlight by id (from list_highlights), OR cancel ALL of the "
                    + "calling player's active highlights when called with no args. Use when "
                    + "the player says \"clear that\", \"never mind\", \"unhighlight the red "
                    + "one\", \"clear all the markers\". Stops the particle pulses "
                    + "immediately; no waiting for natural expiry.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"id\":{\"type\":\"integer\",\"description\":\"Highlight id to clear. "
                    + "Omit to clear all active highlights.\"}"
                    + "},\"required\":[]}";

    private final HighlightRegistry registry;

    public ClearHighlightTool(@Nonnull HighlightRegistry registry) {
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
            return "{\"ok\":false,\"error\":\"no player context — clear_highlight requires an in-game caller\"}";
        }
        Integer idArg = optionalInt(args, "id");
        if (idArg == null) {
            int removed = registry.removeAll(uuid);
            return "{\"ok\":true,\"cleared\":" + removed
                    + ",\"scope\":\"all\""
                    + (removed == 0 ? ",\"note\":\"no active highlights to clear\"" : "")
                    + "}";
        }
        boolean removed = registry.remove(uuid, idArg);
        if (!removed) {
            return "{\"ok\":false,\"error\":\"highlight id " + idArg + " not found or already expired\"}";
        }
        return "{\"ok\":true,\"cleared\":1,\"scope\":\"single\",\"id\":" + idArg + "}";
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
            LOG.log(Level.FINE, "[clear_highlight] UUID resolve failed", t);
            return null;
        }
    }

    @Nullable
    private static Integer optionalInt(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }
}
