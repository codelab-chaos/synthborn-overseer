package com.codelabchaos.synthoverseer.tools.mob;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.npc.entities.NPCEntity;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public final class InspectMobTool implements Tool {

    public static final String NAME = "inspect_mob";

    private static final String DESCRIPTION =
            "Inspect one mob spawned through Overseer mob tools by tracked mob id.";
    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"integer\","
                    + "\"description\":\"Tracked mob id returned by spawn_mob/list_mobs.\"}},\"required\":[\"id\"]}";

    private final MobSpawnRegistry registry;

    public InspectMobTool(@Nonnull MobSpawnRegistry registry) {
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
        context.world().execute(() -> result.complete(inspectOnWorldThread(context, id)));
        return result.get(5, TimeUnit.SECONDS);
    }

    @Nonnull
    private String inspectOnWorldThread(@Nonnull ToolCallContext context, long id) {
        MobSpawnRegistry.Entry e = registry.get(id);
        if (e == null) return "{\"error\":\"no tracked mob with id " + id + "\"}";
        if (!e.ref().isValid()) {
            registry.remove(id);
            return "{\"id\":" + id + ",\"valid\":false,\"error\":\"entity is no longer valid\"}";
        }
        StringBuilder b = new StringBuilder("{");
        b.append("\"id\":").append(e.id()).append(',');
        b.append(MobToolSupport.json("role", e.role())).append(',');
        if (e.model() != null) b.append(MobToolSupport.json("model", e.model())).append(',');
        b.append("\"valid\":true");
        NPCEntity npc = context.store().getComponent(e.ref(), NPCEntity.getComponentType());
        if (npc != null) {
            b.append(',').append(MobToolSupport.json("npc_type_id", npc.getNPCTypeId()));
            b.append(",\"npc_type_index\":").append(npc.getNPCTypeIndex());
            b.append(',').append(MobToolSupport.json("role_name", npc.getRoleName()));
        }
        TransformComponent t = context.store().getComponent(e.ref(), TransformComponent.getComponentType());
        if (t != null && t.getPosition() != null) {
            b.append(",\"position\":[").append(fmt(t.getPosition().x)).append(',')
                    .append(fmt(t.getPosition().y)).append(',').append(fmt(t.getPosition().z)).append(']');
        }
        b.append('}');
        return b.toString();
    }

    private static String fmt(double d) {
        return String.format(java.util.Locale.ROOT, "%.2f", d);
    }
}
