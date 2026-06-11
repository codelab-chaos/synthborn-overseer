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

public final class SpawnMobTool implements Tool {

    private static final Logger LOG = Logger.getLogger(SpawnMobTool.class.getName());

    public static final String NAME = "spawn_mob";

    private static final String DESCRIPTION =
            "Spawn one NPC/mob by role id near the player or at explicit x/y/z. Returns a tracked "
                    + "mob id usable by list_mobs, inspect_mob, move_mob, and despawn_mob. "
                    + "Use search_npc/npc_details first if unsure which role id exists.";
    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"role\":{\"type\":\"string\",\"description\":\"NPC role id, e.g. Kweebec_Sapling.\"},"
                    + "\"model\":{\"type\":\"string\",\"description\":\"Optional model id override; usually omit/null.\"},"
                    + "\"x\":{\"type\":\"number\",\"description\":\"Optional world X. If omitted, spawn near player.\"},"
                    + "\"y\":{\"type\":\"number\",\"description\":\"Optional world Y.\"},"
                    + "\"z\":{\"type\":\"number\",\"description\":\"Optional world Z.\"},"
                    + "\"yaw\":{\"type\":\"number\",\"description\":\"Optional yaw in degrees/radians as Hytale Rotation3f expects; default 0.\"},"
                    + "\"pitch\":{\"type\":\"number\",\"description\":\"Optional pitch; default 0.\"}"
                    + "},\"required\":[\"role\"]}";

    private final MobSpawnRegistry registry;

    public SpawnMobTool(@Nonnull MobSpawnRegistry registry) {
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
        Rotation3f rot = MobToolSupport.rotationFromArgs(args);

        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                Vector3d pos = MobToolSupport.positionFromArgsOrPlayer(context, args, 2.0);
                if (pos == null) {
                    result.complete("{\"error\":\"missing x/y/z and no player TransformComponent available\"}");
                    return;
                }
                result.complete(spawnOnWorldThread(context, role, model.isBlank() ? null : model, pos, rot));
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[spawn_mob] failed", t);
                result.complete("{\"ok\":false,\"error\":\"" + MobToolSupport.escape(t.getMessage()) + "\"}");
            }
        });
        return result.get(10, TimeUnit.SECONDS);
    }

    @Nonnull
    private String spawnOnWorldThread(@Nonnull ToolCallContext context,
                                      @Nonnull String role,
                                      String model,
                                      @Nonnull Vector3d pos,
                                      @Nonnull Rotation3f rot) {
        PlayerRef player = MobToolSupport.player(context);
        if (player == null || player.getUuid() == null) return "{\"ok\":false,\"error\":\"no player context\"}";
        if (context.world().getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(pos.x, pos.z)) == null) {
            return "{\"ok\":false,\"error\":\"target chunk is not loaded\",\"position\":["
                    + fmt(pos.x) + ',' + fmt(pos.y) + ',' + fmt(pos.z) + "]}";
        }
        if (!NPCPlugin.get().hasRoleName(role)) {
            return "{\"ok\":false,\"error\":\"unknown NPC role\",\"role\":\""
                    + MobToolSupport.escape(role) + "\",\"hint\":\"use search_npc first\"}";
        }
        Pair<Ref<EntityStore>, INonPlayerCharacter> spawned =
                NPCPlugin.get().spawnNPC(context.store(), role, model, pos, rot);
        if (spawned == null || spawned.first() == null) {
            return "{\"ok\":false,\"error\":\"NPCPlugin spawn returned null\",\"role\":\""
                    + MobToolSupport.escape(role) + "\"}";
        }
        MobSpawnRegistry.Entry entry = registry.add(player.getUuid(), role, model, spawned.first(), pos);
        return "{\"ok\":true,\"id\":" + entry.id()
                + ",\"role\":\"" + MobToolSupport.escape(role) + "\""
                + (model == null ? "" : ",\"model\":\"" + MobToolSupport.escape(model) + "\"")
                + ",\"position\":[" + fmt(pos.x) + ',' + fmt(pos.y) + ',' + fmt(pos.z) + "]}";
    }

    private static String fmt(double d) {
        return String.format(java.util.Locale.ROOT, "%.2f", d);
    }
}
