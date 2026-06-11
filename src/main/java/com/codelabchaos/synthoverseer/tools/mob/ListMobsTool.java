package com.codelabchaos.synthoverseer.tools.mob;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public final class ListMobsTool implements Tool {

    public static final String NAME = "list_mobs";

    private static final String DESCRIPTION =
            "List mobs spawned through Overseer mob tools. Only tracks Overseer-created mobs, "
                    + "not every NPC in the world.";
    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{\"scope\":{\"type\":\"string\","
                    + "\"description\":\"'player' for your mobs only, or 'all' for all tracked Overseer mobs. Default player.\"}},"
                    + "\"required\":[]}";

    private final MobSpawnRegistry registry;

    public ListMobsTool(@Nonnull MobSpawnRegistry registry) {
        this.registry = registry;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        boolean all = "all".equalsIgnoreCase(MobToolSupport.stringArg(args, "scope"));
        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> {
            UUID owner = all ? null : MobToolSupport.playerUuid(context);
            registry.removeInvalid();
            List<MobSpawnRegistry.Entry> entries = registry.list(owner);
            StringBuilder b = new StringBuilder("{\"mobs\":[");
            for (int i = 0; i < entries.size(); i++) {
                if (i > 0) b.append(',');
                appendEntry(b, context, entries.get(i));
            }
            b.append("],\"count\":").append(entries.size()).append('}');
            result.complete(b.toString());
        });
        return result.get(5, TimeUnit.SECONDS);
    }

    private static void appendEntry(@Nonnull StringBuilder b,
                                    @Nonnull ToolCallContext context,
                                    @Nonnull MobSpawnRegistry.Entry e) {
        b.append('{');
        b.append("\"id\":").append(e.id()).append(',');
        b.append(MobToolSupport.json("role", e.role())).append(',');
        if (e.model() != null) b.append(MobToolSupport.json("model", e.model())).append(',');
        b.append("\"valid\":").append(e.ref().isValid());
        if (e.ref().isValid()) {
            TransformComponent t = context.store().getComponent(e.ref(), TransformComponent.getComponentType());
            if (t != null && t.getPosition() != null) {
                b.append(",\"position\":[").append(fmt(t.getPosition().x)).append(',')
                        .append(fmt(t.getPosition().y)).append(',').append(fmt(t.getPosition().z)).append(']');
            }
        }
        b.append('}');
    }

    private static String fmt(double d) {
        return String.format(java.util.Locale.ROOT, "%.2f", d);
    }
}
