package com.codelabchaos.synthoverseer.tools.memory;

import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Helpers shared by the memory tools. Most importantly the world-thread hop that resolves
 * the calling player's UUID — the memory store needs it for player-scoped operations, but
 * the tools themselves run on the {@code Overseer-LLM} executor thread.
 */
final class MemoryToolSupport {

    static final long WORLD_HOP_TIMEOUT_MS = 5_000L;

    private MemoryToolSupport() {}

    /**
     * Resolve the calling player's UUID by hopping to the world thread to read the PlayerRef
     * component. Returns null if the caller has no player context (RCON / console) or the
     * UUID can't be read.
     */
    @Nullable
    static UUID resolvePlayerUuid(@Nonnull ToolCallContext ctx) throws Exception {
        Ref<EntityStore> playerEntity = ctx.playerEntity();
        if (playerEntity == null) return null;
        CompletableFuture<UUID> f = new CompletableFuture<>();
        ctx.world().execute(() -> {
            try {
                PlayerRef sender = ctx.store().getComponent(playerEntity, PlayerRef.getComponentType());
                f.complete(sender == null ? null : sender.getUuid());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return f.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    /** Compact ok JSON: {@code {"ok":true,"<key>":"<value>"}}. */
    @Nonnull
    static String okMessage(@Nonnull String key, @Nonnull String value) {
        return "{\"ok\":true,\"" + key + "\":\"" + escape(value) + "\"}";
    }

    /** Compact error JSON: {@code {"ok":false,"error":"<message>"}}. */
    @Nonnull
    static String error(@Nonnull String message) {
        return "{\"ok\":false,\"error\":\"" + escape(message) + "\"}";
    }

    @Nonnull
    static String escape(@Nonnull String s) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append(' ');
                case '\t' -> out.append(' ');
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
