package com.codelabchaos.synthoverseer.scene;

import com.codelabchaos.lua.LuaHost;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.BlockSnapshots;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.codelabchaos.synthoverseer.tools.place.ground.GazeRaycast;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.math.vector.Rotation3f;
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
    private static final double RAY_STEP = 0.5D;
    private static final double MAX_RAY_DISTANCE = 256.0D;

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
    @Nullable
    public Integer groundY(int x, int z) {
        return onWorldThread(() -> {
            WorldChunk chunk = context.world().getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(x, z));
            if (chunk == null) return null;
            int lx = x & 31;
            int lz = z & 31;
            for (int y = 255; y >= 0; y--) {
                String id = names.name(chunk.getBlock(lx, y, lz));
                if (!isAir(id)) {
                    return y;
                }
            }
            return null;
        });
    }

    @Override
    @Nonnull
    public Map<String, Object> rayScan(double startX, double startY, double startZ,
                                       double dx, double dy, double dz, double maxDist) {
        return onWorldThread(() -> {
            double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (length <= 0.000001D) throw new IllegalArgumentException("ray_scan direction must be non-zero");
            double cappedDist = Math.max(0.0D, Math.min(maxDist, MAX_RAY_DISTANCE));
            double nx = dx / length;
            double ny = dy / length;
            double nz = dz / length;

            int lastX = Integer.MIN_VALUE;
            int lastY = Integer.MIN_VALUE;
            int lastZ = Integer.MIN_VALUE;
            for (double d = 0.0D; d <= cappedDist; d += RAY_STEP) {
                int x = (int) Math.floor(startX + nx * d);
                int y = (int) Math.floor(startY + ny * d);
                int z = (int) Math.floor(startZ + nz * d);
                if (x == lastX && y == lastY && z == lastZ) continue;
                lastX = x;
                lastY = y;
                lastZ = z;
                if (y < 0 || y > 255) {
                    return rayMiss("out_of_bounds", cappedDist);
                }
                WorldChunk chunk = context.world().getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(x, z));
                if (chunk == null) {
                    Map<String, Object> out = rayMiss("UNLOADED", cappedDist);
                    out.put("x", x);
                    out.put("y", y);
                    out.put("z", z);
                    out.put("d", d);
                    return out;
                }
                String id = names.name(chunk.getBlock(x & 31, y, z & 31));
                if (!isAir(id)) {
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("hit", true);
                    out.put("id", id);
                    out.put("x", x);
                    out.put("y", y);
                    out.put("z", z);
                    out.put("d", d);
                    return out;
                }
            }
            return rayMiss("no_hit", cappedDist);
        });
    }

    @Override
    @Nonnull
    public Map<String, Object> lookTarget(double maxDist) {
        return onWorldThread(() -> {
            Ref<EntityStore> playerEntity = requirePlayer();
            PlayerRef playerRef = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
            TransformComponent transform = context.store().getComponent(playerEntity, TransformComponent.getComponentType());
            if (playerRef == null) throw new IllegalStateException("caller has no PlayerRef component");
            if (transform == null) throw new IllegalStateException("caller has no TransformComponent");

            var look = context.plugin().playerLookTracker().snapshot(playerRef, transform.getRotation());
            Rotation3f rotation = look == null ? null : look.rotation();
            if (rotation == null) {
                Map<String, Object> out = rayMiss("no_rotation", clampLookDistance(maxDist));
                out.put("source", "unavailable");
                return out;
            }

            Vector3d pos = transform.getPosition();
            Vector3d eye = new Vector3d(pos.x, pos.y + 1.6D, pos.z);
            int capped = (int) Math.round(clampLookDistance(maxDist));
            GazeRaycast.Hit hit = GazeRaycast.firstHit(context.world(), eye, rotation, capped, names);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("max_dist", capped);
            out.put("yaw", (double) rotation.yaw());
            out.put("pitch", (double) rotation.pitch());
            out.put("source", look.source());
            out.put("age_ms", look.ageMillis());
            if (hit == null) {
                out.put("hit", false);
                out.put("reason", "no_hit");
                return out;
            }
            out.put("hit", true);
            out.put("id", hit.blockName());
            out.put("x", hit.x());
            out.put("y", hit.y());
            out.put("z", hit.z());
            out.put("d", hit.distance());
            return out;
        });
    }

    @Override
    public boolean setBlock(int x, int y, int z, @Nonnull String blockId) {
        return fillBox(x, y, z, x, y, z, blockId) == 1;
    }

    @Override
    @Nonnull
    public Map<String, Object> markerStack(int x, int y, int z, @Nonnull String blockId, int height) {
        return onWorldThread(() -> {
            int h = Math.max(1, Math.min(8, height));
            if (y < 0 || y + h - 1 > 255) throw new IllegalArgumentException("marker_stack y out of bounds");
            BlockType blockType = BlockType.fromString(blockId);
            if (blockType == null || blockType.isUnknown()) {
                throw new IllegalArgumentException("unknown block id '" + blockId + "'");
            }
            int rawId = BlockType.getBlockIdOrUnknown(blockId, "lua marker_stack", new Object[0]);
            if (rawId == BlockType.UNKNOWN_ID) throw new IllegalArgumentException("unknown block id '" + blockId + "'");

            int[] snapshot = BlockSnapshots.capture(context.world(), x, y, z, 1, h, 1);
            int written = 0;
            for (int dy = 0; dy < h; dy++) {
                WorldChunk chunk = context.world().getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(x, z));
                if (chunk == null) break;
                chunk.setBlock(x & 31, y + dy, z & 31, rawId, blockType, 0, 0, 0);
                chunk.markNeedsSaving();
                written++;
            }
            long journalId = appendJournal("lua_marker_stack", blockId + " marker x" + written,
                    x, y, z, new int[]{1, h, 1},
                    x, y, z, 1, h, 1, snapshot);

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", written == h);
            out.put("x", x);
            out.put("y", y);
            out.put("z", z);
            out.put("height", h);
            out.put("block", blockId);
            out.put("placed", written);
            if (journalId > 0) out.put("journal_id", journalId);
            out.put("undo", "undo_last_placement");
            return out;
        });
    }

    @Override
    @Nonnull
    public Map<String, Object> tempBlock(int x, int y, int z, @Nonnull String blockId) {
        return onWorldThread(() -> {
            WriteResult result = writeOneBlock(x, y, z, blockId, "lua temp_block");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", result.ok());
            out.put("x", x);
            out.put("y", y);
            out.put("z", z);
            out.put("block", blockId);
            out.put("previous", result.previousName());
            if (!result.ok()) out.put("reason", result.reason());
            return out;
        });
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
    private WriteResult writeOneBlock(int x, int y, int z, @Nonnull String blockId, @Nonnull String source) {
        if (y < 0 || y > 255) {
            return new WriteResult(false, "EMPTY", "out_of_bounds");
        }
        WorldChunk chunk = context.world().getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(x, z));
        if (chunk == null) {
            return new WriteResult(false, "UNLOADED", "UNLOADED");
        }

        int lx = x & 31;
        int lz = z & 31;
        String previous = names.name(chunk.getBlock(lx, y, lz));
        int rawId;
        BlockType blockType;
        if (isAir(blockId)) {
            rawId = BlockType.EMPTY_ID;
            blockType = null;
        } else {
            blockType = BlockType.fromString(blockId);
            if (blockType == null || blockType.isUnknown()) {
                throw new IllegalArgumentException("unknown block id '" + blockId + "'");
            }
            rawId = BlockType.getBlockIdOrUnknown(blockId, source, new Object[0]);
            if (rawId == BlockType.UNKNOWN_ID) {
                throw new IllegalArgumentException("unknown block id '" + blockId + "'");
            }
        }

        chunk.setBlock(lx, y, lz, rawId, blockType, 0, 0, 0);
        chunk.markNeedsSaving();
        return new WriteResult(true, previous, null);
    }

    @Nonnull
    private static String normalisePrefabId(@Nonnull String raw) {
        String s = raw.trim();
        if (s.startsWith("/")) s = s.substring(1).trim();
        if (!s.endsWith(".prefab.json")) s = s + ".prefab.json";
        return s;
    }

    private static boolean isAir(@Nonnull String id) {
        return "Air".equalsIgnoreCase(id) || "EMPTY".equalsIgnoreCase(id);
    }

    private record WriteResult(boolean ok, @Nonnull String previousName, @Nullable String reason) {}

    private static double clampLookDistance(double maxDist) {
        if (!Double.isFinite(maxDist)) return 80.0D;
        return Math.max(1.0D, Math.min(maxDist, MAX_RAY_DISTANCE));
    }

    @Nonnull
    private static Map<String, Object> rayMiss(@Nonnull String reason, double maxDist) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("hit", false);
        out.put("reason", reason);
        out.put("max_dist", maxDist);
        return out;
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
