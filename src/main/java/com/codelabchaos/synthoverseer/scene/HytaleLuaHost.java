package com.codelabchaos.synthoverseer.scene;

import com.codelabchaos.lua.LuaHost;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.BlockSnapshots;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.Direction;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.particle.config.WorldParticle;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.time.TimeModule;
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource;
import com.hypixel.hytale.server.core.prefab.PrefabStore;
import com.hypixel.hytale.server.core.prefab.selection.standard.BlockSelection;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3i;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Hytale-backed implementation of the sandbox host API advertised by {@link LuaApiCatalog}.
 * Lua runs on a scene thread; every live world read/write hops synchronously to Hytale's world
 * thread through {@link ToolCallContext#world()}.
 */
public final class HytaleLuaHost implements LuaHost {

    private static final Logger LOG = Logger.getLogger(HytaleLuaHost.class.getName());

    private static final long WORLD_CALL_TIMEOUT_MS = 5_000L;
    private static final int MAX_FILL_VOLUME = 512;

    private final ToolCallContext context;
    private final PlacementJournal journal;
    private final Consumer<String> output;
    private final BlockNameRegistry names = new BlockNameRegistry();

    public HytaleLuaHost(@Nonnull ToolCallContext context,
                         @Nonnull PlacementJournal journal,
                         @Nonnull Consumer<String> output) {
        this.context = context;
        this.journal = journal;
        this.output = output;
    }

    @Override
    public void say(@Nonnull String message) {
        output.accept(message);
    }

    @Override
    @Nonnull
    public Map<String, Object> player() {
        return onWorldThread(() -> {
            Ref<EntityStore> playerEntity = requirePlayer();
            Store<EntityStore> store = context.store();
            PlayerRef playerRef = store.getComponent(playerEntity, PlayerRef.getComponentType());
            TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
            if (playerRef == null) throw new IllegalStateException("caller has no PlayerRef component");
            if (transform == null) throw new IllegalStateException("caller has no TransformComponent");
            Vector3d pos = transform.getPosition();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("name", playerRef.getUsername());
            out.put("uuid", String.valueOf(playerRef.getUuid()));
            out.put("x", Math.floor(pos.x));
            out.put("y", Math.floor(pos.y));
            out.put("z", Math.floor(pos.z));
            out.put("exact_x", pos.x);
            out.put("exact_y", pos.y);
            out.put("exact_z", pos.z);
            if (transform.getRotation() != null) {
                out.put("yaw", (double) transform.getRotation().yaw());
                out.put("pitch", (double) transform.getRotation().pitch());
            }
            return out;
        });
    }

    @Override
    @Nonnull
    public String getBlock(int x, int y, int z) {
        return onWorldThread(() -> {
            if (y < 0 || y > 255) return "EMPTY";
            WorldChunk chunk = context.world().getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(x, z));
            if (chunk == null) return "UNLOADED";
            int id = chunk.getBlock(x & 31, y, z & 31);
            return names.name(id);
        });
    }

    @Override
    public boolean setBlock(int x, int y, int z, @Nonnull String blockId) {
        return fillBox(x, y, z, x, y, z, blockId) == 1;
    }

    @Override
    public int fillBox(int x1, int y1, int z1, int x2, int y2, int z2, @Nonnull String blockId) {
        return onWorldThread(() -> {
            int minX = Math.min(x1, x2), maxX = Math.max(x1, x2);
            int minY = Math.min(y1, y2), maxY = Math.max(y1, y2);
            int minZ = Math.min(z1, z2), maxZ = Math.max(z1, z2);
            if (minY < 0 || maxY > 255) throw new IllegalArgumentException("fill_box y must be 0..255");
            int dimX = maxX - minX + 1;
            int dimY = maxY - minY + 1;
            int dimZ = maxZ - minZ + 1;
            int volume = dimX * dimY * dimZ;
            if (volume > MAX_FILL_VOLUME) {
                throw new IllegalArgumentException("fill_box volume " + volume + " exceeds cap " + MAX_FILL_VOLUME);
            }
            BlockType blockType = BlockType.fromString(blockId);
            if (blockType == null || blockType.isUnknown()) {
                throw new IllegalArgumentException("unknown block id '" + blockId + "'");
            }
            int rawId = BlockType.getBlockIdOrUnknown(blockId, "lua fill_box", new Object[0]);
            if (rawId == BlockType.UNKNOWN_ID) throw new IllegalArgumentException("unknown block id '" + blockId + "'");

            int[] snapshot = BlockSnapshots.capture(context.world(), minX, minY, minZ, dimX, dimY, dimZ);
            int written = 0;
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    WorldChunk chunk = context.world().getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(x, z));
                    if (chunk == null) continue;
                    int lx = x & 31;
                    int lz = z & 31;
                    for (int y = minY; y <= maxY; y++) {
                        chunk.setBlock(lx, y, lz, rawId, blockType, 0, 0, 0);
                        written++;
                    }
                    chunk.markNeedsSaving();
                }
            }
            appendJournal("lua_blocks", blockId + " fill_box x" + written,
                    minX, minY, minZ, new int[]{dimX, dimY, dimZ},
                    minX, minY, minZ, dimX, dimY, dimZ, snapshot);
            return written;
        });
    }

    @Override
    @Nonnull
    public Map<String, Object> placePrefab(@Nonnull String prefabId, int x, int y, int z) {
        return onWorldThread(() -> {
            Ref<EntityStore> playerEntity = requirePlayer();
            PlayerRef sender = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
            if (sender == null) throw new IllegalStateException("caller has no PlayerRef component");
            String id = normalisePrefabId(prefabId);
            BlockSelection selection = resolvePrefab(id);
            if (selection == null) throw new IllegalArgumentException("prefab '" + id + "' not found");

            int snapMinX = x, snapMinY = y, snapMinZ = z;
            int dimX = 0, dimY = 0, dimZ = 0;
            int[] snapshot = null;
            if (selection.hasSelectionBounds()) {
                Vector3i mn = selection.getSelectionMin();
                Vector3i mx = selection.getSelectionMax();
                snapMinX = x + mn.x;
                snapMinY = y + mn.y;
                snapMinZ = z + mn.z;
                dimX = mx.x - mn.x + 1;
                dimY = mx.y - mn.y + 1;
                dimZ = mx.z - mn.z + 1;
                int volume = dimX * dimY * dimZ;
                if (volume > 0 && volume <= PlacementJournal.MAX_SNAPSHOT_VOLUME) {
                    snapshot = BlockSnapshots.capture(context.world(), snapMinX, snapMinY, snapMinZ,
                            dimX, dimY, dimZ);
                }
            }
            selection.place(sender, context.world(), new Vector3i(x, y, z), null);
            long journalId = appendJournal("lua_prefab", id, x, y, z, new int[]{dimX, dimY, dimZ},
                    snapMinX, snapMinY, snapMinZ, dimX, dimY, dimZ, snapshot);

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("prefab_id", id);
            out.put("x", x);
            out.put("y", y);
            out.put("z", z);
            if (journalId > 0) out.put("journal_id", journalId);
            return out;
        });
    }

    @Override
    public boolean particle(@Nonnull String particleId, double x, double y, double z) {
        return onWorldThread(() -> {
            Ref<EntityStore> playerEntity = requirePlayer();
            WorldParticle particle = new WorldParticle(
                    particleId,
                    new Color((byte) 0, (byte) 96, (byte) 127),
                    0.75f,
                    new Vector3f(0, 0, 0),
                    new Direction(0f, 0f, 0f));
            ParticleUtil.spawnParticleEffect(particle,
                    new Vector3d(x, y, z),
                    List.of(playerEntity),
                    context.store());
            return true;
        });
    }

    @Override
    @Nonnull
    public Map<String, Object> getTime() {
        return onWorldThread(() -> {
            ResourceType<EntityStore, WorldTimeResource> rt = TimeModule.get().getWorldTimeResourceType();
            WorldTimeResource wtr = context.store().getResource(rt);
            if (wtr == null) throw new IllegalStateException("WorldTimeResource not present");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("hour", wtr.getCurrentHour());
            out.put("day_progress", wtr.getDayProgress());
            out.put("moon_phase", wtr.getMoonPhase());
            out.put("sunlight_factor", wtr.getSunlightFactor());
            if (wtr.getGameDateTime() != null) out.put("date_time", wtr.getGameDateTime().toString());
            return out;
        });
    }

    @Nonnull
    private Ref<EntityStore> requirePlayer() {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) throw new IllegalStateException("script requires an in-game player context");
        return playerEntity;
    }

    private long appendJournal(@Nonnull String kind,
                               @Nonnull String label,
                               int originX, int originY, int originZ,
                               @Nullable int[] size,
                               int snapMinX, int snapMinY, int snapMinZ,
                               int snapDimX, int snapDimY, int snapDimZ,
                               @Nullable int[] snapshot) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) return 0L;
        PlayerRef playerRef = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
        UUID uuid = playerRef == null ? null : playerRef.getUuid();
        if (uuid == null) return 0L;
        return journal.append(uuid, kind, label, originX, originY, originZ, size,
                snapMinX, snapMinY, snapMinZ, snapDimX, snapDimY, snapDimZ, snapshot);
    }

    @Nonnull
    private static String normalisePrefabId(@Nonnull String raw) {
        String s = raw.trim();
        if (s.startsWith("/")) s = s.substring(1).trim();
        if (!s.endsWith(".prefab.json")) s = s + ".prefab.json";
        return s;
    }

    @Nullable
    private static BlockSelection resolvePrefab(@Nonnull String id) {
        PrefabStore store;
        try {
            store = PrefabStore.get();
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[lua] PrefabStore.get() failed", t);
            return null;
        }
        BlockSelection sel = tryLookup(store::getAssetPrefab, id);
        if (sel != null) return sel;
        sel = tryLookup(store::getAssetPrefabFromAnyPack, id);
        if (sel != null) return sel;
        return tryLookup(store::getServerPrefab, id);
    }

    @Nullable
    private static BlockSelection tryLookup(@Nonnull Function<String, BlockSelection> lookup,
                                            @Nonnull String id) {
        try {
            return lookup.apply(id);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private <T> T onWorldThread(@Nonnull java.util.concurrent.Callable<T> call) {
        CompletableFuture<T> f = new CompletableFuture<>();
        World world = context.world();
        world.execute(() -> {
            try {
                f.complete(call.call());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        try {
            return f.get(WORLD_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof RuntimeException re) throw re;
            throw new IllegalStateException(cause.getMessage() == null
                    ? cause.getClass().getSimpleName()
                    : cause.getMessage(), cause);
        }
    }
}
