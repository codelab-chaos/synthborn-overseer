package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.command.system.CommandManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

final class WorldgenCommandDispatch {

    private static final Logger LOG = Logger.getLogger(WorldgenCommandDispatch.class.getName());
    private static final long DISPATCH_TIMEOUT_MS = 30_000L;
    private static final long WORLD_HOP_TIMEOUT_MS = 32_000L;

    private WorldgenCommandDispatch() {}

    @Nonnull
    static Map<String, Object> dispatch(@Nonnull ToolCallContext context, @Nonnull String commandLine) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return error(commandLine, "no player context; this worldgen command requires an in-game caller");
        }

        String normalized = commandLine.startsWith("/") ? commandLine.substring(1).trim() : commandLine.trim();
        CompletableFuture<Map<String, Object>> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                result.complete(dispatchOnWorldThread(playerEntity, context, normalized));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[worldgen_command] cmd=" + normalized + " world-hop failed", t);
            return error(normalized, "world-thread hop failed: " + String.valueOf(t.getMessage()));
        }
    }

    @Nonnull
    private static Map<String, Object> dispatchOnWorldThread(@Nonnull Ref<EntityStore> playerEntity,
                                                             @Nonnull ToolCallContext context,
                                                             @Nonnull String commandLine) {
        PlayerRef sender = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
        if (sender == null) {
            return error(commandLine, "caller has no PlayerRef component");
        }

        CompletableFuture<Void> dispatch;
        try {
            dispatch = CommandManager.get().handleCommand(sender, commandLine);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[worldgen_command] by=" + safeUsername(sender)
                    + " cmd=" + commandLine + " dispatch threw", t);
            return error(commandLine, "dispatch threw: " + String.valueOf(t.getMessage()));
        }
        if (dispatch == null) {
            return error(commandLine, "dispatch returned null");
        }

        try {
            dispatch.get(DISPATCH_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[worldgen_command] by=" + safeUsername(sender)
                    + " cmd=" + commandLine + " await failed", t);
            return error(commandLine, "await failed: " + String.valueOf(t.getMessage()));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("command", commandLine);
        out.put("sender", safeUsername(sender));
        return out;
    }

    @Nonnull
    private static Map<String, Object> error(@Nonnull String commandLine, @Nonnull String message) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", false);
        out.put("command", commandLine);
        out.put("error", message);
        return out;
    }

    @Nonnull
    private static String safeUsername(@Nonnull PlayerRef playerRef) {
        try {
            return playerRef.getUsername();
        } catch (Throwable ignored) {
            return "<unknown>";
        }
    }
}
