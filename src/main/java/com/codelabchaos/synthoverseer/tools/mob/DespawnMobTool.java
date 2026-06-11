package com.codelabchaos.synthoverseer.tools.mob;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.RemoveReason;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public final class DespawnMobTool implements Tool {

    public static final String NAME = "despawn_mob";

    private static final String DESCRIPTION =
            "Despawn one tracked mob that was spawned through Overseer mob tools. Cannot despawn arbitrary world NPCs.";
    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"integer\","
                    + "\"description\":\"Tracked mob id returned by spawn_mob/list_mobs.\"}},\"required\":[\"id\"]}";

    private final MobSpawnRegistry registry;

    public DespawnMobTool(@Nonnull MobSpawnRegistry registry) {
        this.registry = registry;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        long id = MobToolSupport.intArg(args.get("id"), -1, -1, Integer.MAX_VALUE);
        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> result.complete(despawnOnWorldThread(context, id)));
        return result.get(5, TimeUnit.SECONDS);
    }

    @Nonnull
    private String despawnOnWorldThread(@Nonnull ToolCallContext context, long id) {
        MobSpawnRegistry.Entry e = registry.remove(id);
        if (e == null) return "{\"ok\":false,\"error\":\"no tracked mob with id " + id + "\"}";
        if (e.ref().isValid()) {
            context.store().removeEntity(e.ref(), RemoveReason.REMOVE);
            return "{\"ok\":true,\"id\":" + id + ",\"despawned\":true}";
        }
        return "{\"ok\":true,\"id\":" + id + ",\"despawned\":false,\"note\":\"entity was already invalid\"}";
    }
}
