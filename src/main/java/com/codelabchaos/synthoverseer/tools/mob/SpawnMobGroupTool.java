package com.codelabchaos.synthoverseer.tools.mob;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.npc.INonPlayerCharacter;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;
import it.unimi.dsi.fastutil.Pair;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class SpawnMobGroupTool implements Tool {

    private static final Logger LOG = Logger.getLogger(SpawnMobGroupTool.class.getName());

    public static final String NAME = "spawn_mob_group";

    private static final String DESCRIPTION =
            "Spawn a small group of the same NPC/mob role around a center. Caps count at 12 and "
                    + "returns tracked mob ids.";
    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"role\":{\"type\":\"string\",\"description\":\"NPC role id.\"},"
                    + "\"model\":{\"type\":\"string\",\"description\":\"Optional model id override.\"},"
                    + "\"count\":{\"type\":\"integer\",\"description\":\"Number to spawn, capped 1-12. Default 3.\"},"
                    + "\"radius\":{\"type\":\"number\",\"description\":\"Spawn radius around center. Default 3.\"},"
                    + "\"x\":{\"type\":\"number\"},\"y\":{\"type\":\"number\"},\"z\":{\"type\":\"number\"}"
                    + "},\"required\":[\"role\"]}";

    private final MobSpawnRegistry registry;

    public SpawnMobGroupTool(@Nonnull MobSpawnRegistry registry) {
        this.registry = registry;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        String role = MobToolSupport.stringArg(args, "role");
        if (role.isBlank()) return "{\"error\":\"missing role\"}";
        String model = MobToolSupport.stringArg(args, "model");
        int count = MobToolSupport.intArg(args.get("count"), 3, 1, 12);
        double radius = Math.max(1.0, Math.min(12.0, MobToolSupport.number(args.get("radius")) == null
                ? 3.0 : MobToolSupport.number(args.get("radius"))));

        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                Vector3d center = MobToolSupport.positionFromArgsOrPlayer(context, args, 3.0);
                if (center == null) {
                    result.complete("{\"error\":\"missing x/y/z and no player TransformComponent available\"}");
                    return;
                }
                result.complete(spawnGroup(context, role, model.isBlank() ? null : model, center, radius, count));
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[spawn_mob_group] failed", t);
                result.complete("{\"ok\":false,\"error\":\"" + MobToolSupport.escape(t.getMessage()) + "\"}");
            }
        });
        return result.get(15, TimeUnit.SECONDS);
    }

    @Nonnull
    private String spawnGroup(@Nonnull ToolCallContext context,
                              @Nonnull String role,
                              String model,
                              @Nonnull Vector3d center,
                              double radius,
                              int count) {
        PlayerRef player = MobToolSupport.player(context);
        if (player == null || player.getUuid() == null) return "{\"ok\":false,\"error\":\"no player context\"}";
        if (!NPCPlugin.get().hasRoleName(role)) {
            return "{\"ok\":false,\"error\":\"unknown NPC role\",\"role\":\""
                    + MobToolSupport.escape(role) + "\",\"hint\":\"use search_npc first\"}";
        }
        StringBuilder ids = new StringBuilder("[");
        int spawnedCount = 0;
        for (int i = 0; i < count; i++) {
            double angle = (Math.PI * 2.0 * i) / Math.max(1, count);
            Vector3d pos = new Vector3d(center.x + Math.cos(angle) * radius, center.y, center.z + Math.sin(angle) * radius);
            if (context.world().getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(pos.x, pos.z)) == null) continue;
            Pair<Ref<EntityStore>, INonPlayerCharacter> spawned =
                    NPCPlugin.get().spawnNPC(context.store(), role, model, pos, new Rotation3f(0, 0, 0));
            if (spawned == null || spawned.first() == null) continue;
            MobSpawnRegistry.Entry entry = registry.add(player.getUuid(), role, model, spawned.first(), pos);
            if (spawnedCount > 0) ids.append(',');
            ids.append(entry.id());
            spawnedCount++;
        }
        ids.append(']');
        return "{\"ok\":" + (spawnedCount > 0)
                + ",\"role\":\"" + MobToolSupport.escape(role) + "\",\"spawned\":"
                + spawnedCount + ",\"ids\":" + ids + "}";
    }
}
