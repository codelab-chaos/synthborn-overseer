package com.codelabchaos.synthoverseer.tools.tags;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.entity.entities.ProjectileComponent;
import com.hypixel.hytale.server.core.entity.nameplate.Nameplate;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Sets persistent Overseer metadata on a voxel and optionally makes it visible in-world. */
public final class SetVoxelTagTool implements Tool {

    private static final Logger LOG = Logger.getLogger(SetVoxelTagTool.class.getName());

    public static final String NAME = "set_voxel_tag";
    private static final int MAX_OFFSET = 64;
    private static final int MAX_TEXT_CHARS = 160;
    private static final long WORLD_HOP_TIMEOUT_MS = 5_000L;

    private static final String[] MARKER_BLOCK_CANDIDATES = {
            "Furniture_Village_Sign",
            "Furniture_Crude_Sign",
            "Furniture_Construction_Sign",
            "Build_White_Fence",
            "Debug_Spawn_Marker_Block",
            "Rock_Stone"
    };

    private static final String DESCRIPTION =
            "Set or replace an Overseer voxel tag at a coordinate, with optional visible marker "
                    + "and floating nameplate text. Use this for signposts, labels, warnings, "
                    + "work notes, and creator annotations. If x/y/z are omitted, dx/dy/dz are "
                    + "relative to the player. The text is persisted in voxel_tags.json; the "
                    + "hologram uses Hytale's entity Nameplate surface.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"text\":{\"type\":\"string\",\"description\":\"Tag text, capped at "
                    + MAX_TEXT_CHARS + " characters.\"},"
                    + "\"kind\":{\"type\":\"string\",\"description\":\"Short category such as note, warning, label, task, town_plan. Default note.\"},"
                    + "\"x\":{\"type\":\"integer\",\"description\":\"Absolute voxel x. If omitted, use player x + dx.\"},"
                    + "\"y\":{\"type\":\"integer\",\"description\":\"Absolute voxel y. If omitted, use player y + dy.\"},"
                    + "\"z\":{\"type\":\"integer\",\"description\":\"Absolute voxel z. If omitted, use player z + dz.\"},"
                    + "\"dx\":{\"type\":\"integer\",\"description\":\"Player-relative x offset when x/y/z are omitted. Capped at +/-"
                    + MAX_OFFSET + ".\"},"
                    + "\"dy\":{\"type\":\"integer\",\"description\":\"Player-relative y offset when x/y/z are omitted. Capped at +/-"
                    + MAX_OFFSET + ".\"},"
                    + "\"dz\":{\"type\":\"integer\",\"description\":\"Player-relative z offset when x/y/z are omitted. Capped at +/-"
                    + MAX_OFFSET + ".\"},"
                    + "\"place_marker\":{\"type\":\"boolean\",\"description\":\"Place a visible sign/fence marker one block above the tagged voxel. Default true.\"},"
                    + "\"spawn_hologram\":{\"type\":\"boolean\",\"description\":\"Spawn floating Nameplate text above the marker. Default true.\"},"
                    + "\"marker_block\":{\"type\":\"string\",\"description\":\"Optional block id for marker. Defaults to a sign/fence fallback list.\"}"
                    + "},\"required\":[\"text\"]}";

    private final VoxelTagStore store;
    private final VoxelTagHologramRegistry holograms;

    public SetVoxelTagTool(@Nonnull VoxelTagStore store, @Nonnull VoxelTagHologramRegistry holograms) {
        this.store = store;
        this.holograms = holograms;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isToolEnabled(NAME, true);
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        String text = normalizeText(stringArg(args, "text", ""));
        if (text.isBlank()) return "{\"error\":\"missing non-empty text\"}";
        if (text.length() > MAX_TEXT_CHARS) text = text.substring(0, MAX_TEXT_CHARS);
        String kind = normalizeKind(stringArg(args, "kind", "note"));
        boolean explicit = hasNumber(args, "x") && hasNumber(args, "y") && hasNumber(args, "z");
        int x = intArg(args, "x", 0);
        int y = intArg(args, "y", 0);
        int z = intArg(args, "z", 0);
        int dx = clampOffset(intArg(args, "dx", 0));
        int dy = clampOffset(intArg(args, "dy", 0));
        int dz = clampOffset(intArg(args, "dz", 0));
        boolean placeMarker = boolArg(args, "place_marker", true);
        boolean spawnHologram = boolArg(args, "spawn_hologram", true);
        String requestedMarkerBlock = stringArg(args, "marker_block", "").trim();

        if (!explicit && context.playerEntity() == null) {
            return "{\"error\":\"x/y/z required without player context\"}";
        }

        String finalText = text;
        World world = context.world();
        Store<EntityStore> entityStore = context.store();
        Ref<EntityStore> playerEntity = context.playerEntity();
        CompletableFuture<String> result = new CompletableFuture<>();
        world.execute(() -> {
            try {
                result.complete(setOnWorldThread(world, entityStore, playerEntity, explicit,
                        x, y, z, dx, dy, dz, finalText, kind,
                        placeMarker, spawnHologram, requestedMarkerBlock));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });

        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[set_voxel_tag] world-hop failed", t);
            return "{\"error\":\"world-thread hop failed: " + q(String.valueOf(t.getMessage())) + "\"}";
        }
    }

    @Nonnull
    private String setOnWorldThread(@Nonnull World world,
                                    @Nonnull Store<EntityStore> entityStore,
                                    @Nullable Ref<EntityStore> playerEntity,
                                    boolean explicit,
                                    int x,
                                    int y,
                                    int z,
                                    int dx,
                                    int dy,
                                    int dz,
                                    @Nonnull String text,
                                    @Nonnull String kind,
                                    boolean placeMarker,
                                    boolean spawnHologram,
                                    @Nonnull String requestedMarkerBlock) {
        int tx = x, ty = y, tz = z;
        PlayerRef playerRef = null;
        if (playerEntity != null) {
            playerRef = entityStore.getComponent(playerEntity, PlayerRef.getComponentType());
        }
        if (!explicit) {
            TransformComponent transform = playerEntity == null
                    ? null
                    : entityStore.getComponent(playerEntity, TransformComponent.getComponentType());
            if (transform == null) {
                return "{\"error\":\"player has no TransformComponent; pass explicit x/y/z\"}";
            }
            Vector3d pos = transform.getPosition();
            tx = (int) Math.floor(pos.x) + dx;
            ty = (int) Math.floor(pos.y) + dy;
            tz = (int) Math.floor(pos.z) + dz;
        }
        if (ty < 0 || ty > 255) {
            return "{\"error\":\"tag y out of bounds\"}";
        }

        UUID playerUuid = playerRef == null ? null : playerRef.getUuid();
        String playerName = playerRef == null ? null : playerRef.getUsername();
        VoxelTagStore.Entry entry = store.put(world.getName(), tx, ty, tz, text, kind,
                playerUuid, playerName, placeMarker, spawnHologram);

        Ref<EntityStore> previous = holograms.remove(entry.id());
        if (previous != null) {
            try {
                entityStore.removeEntity(previous, RemoveReason.REMOVE);
            } catch (Throwable ignored) {
                // It may already have unloaded/removed.
            }
        }

        MarkerResult marker = placeMarker
                ? placeMarker(world, tx, ty + 1, tz, requestedMarkerBlock)
                : MarkerResult.skipped();
        HologramResult hologram = spawnHologram
                ? spawnHologram(world, entityStore, entry.id(), text, tx + 0.5, ty + 2.35, tz + 0.5)
                : HologramResult.skipped();

        VoxelTagStore.Entry updated = store.updateSurfaces(entry, marker.placed(), marker.block(),
                hologram.spawned(), hologram.uuid());

        LOG.info("[set_voxel_tag] id=" + updated.id() + " world=" + updated.world()
                + " pos=(" + tx + "," + ty + "," + tz + ") marker=" + marker.placed()
                + " hologram=" + hologram.spawned() + " by="
                + (playerName == null ? "<unknown>" : playerName));

        StringBuilder b = new StringBuilder(256);
        b.append("{\"ok\":true");
        b.append(",\"id\":").append(updated.id());
        b.append(",\"world\":\"").append(q(updated.world())).append('"');
        b.append(",\"voxel\":[").append(tx).append(',').append(ty).append(',').append(tz).append(']');
        b.append(",\"text\":\"").append(q(updated.text())).append('"');
        b.append(",\"kind\":\"").append(q(updated.kind())).append('"');
        b.append(",\"marker\":{\"requested\":").append(placeMarker)
                .append(",\"placed\":").append(marker.placed());
        if (marker.block() != null) b.append(",\"block\":\"").append(q(marker.block())).append('"');
        if (marker.error() != null) b.append(",\"error\":\"").append(q(marker.error())).append('"');
        b.append('}');
        b.append(",\"hologram\":{\"requested\":").append(spawnHologram)
                .append(",\"spawned\":").append(hologram.spawned());
        if (hologram.uuid() != null) b.append(",\"uuid\":\"").append(hologram.uuid()).append('"');
        if (hologram.error() != null) b.append(",\"error\":\"").append(q(hologram.error())).append('"');
        b.append("},\"note\":\"text is persisted in voxel_tags.json; hologram cleanup is reliable for this server session\"");
        b.append('}');
        return b.toString();
    }

    @Nonnull
    private MarkerResult placeMarker(@Nonnull World world,
                                     int x,
                                     int y,
                                     int z,
                                     @Nonnull String requestedMarkerBlock) {
        if (y < 0 || y > 255) return new MarkerResult(false, null, "marker y out of bounds");
        String[] candidates = requestedMarkerBlock.isBlank()
                ? MARKER_BLOCK_CANDIDATES
                : prepend(requestedMarkerBlock, MARKER_BLOCK_CANDIDATES);
        String lastError = null;
        for (String blockIdText : candidates) {
            try {
                BlockType blockType = BlockType.fromString(blockIdText);
                if (blockType == null || blockType.isUnknown()) {
                    lastError = "unknown block " + blockIdText;
                    continue;
                }
                int blockId = BlockType.getBlockIdOrUnknown(blockIdText, "set_voxel_tag marker", new Object[0]);
                if (blockId == BlockType.UNKNOWN_ID) {
                    lastError = "unknown block id " + blockIdText;
                    continue;
                }
                WorldChunk chunk = world.getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(x, z));
                if (chunk == null) return new MarkerResult(false, null, "marker chunk not loaded");
                chunk.setBlock(x & 31, y, z & 31, blockId, blockType, 0, 0, 0);
                chunk.markNeedsSaving();
                return new MarkerResult(true, blockIdText, null);
            } catch (Throwable t) {
                lastError = blockIdText + ": " + t.getMessage();
            }
        }
        return new MarkerResult(false, null, lastError == null ? "no marker candidates" : lastError);
    }

    @Nonnull
    private HologramResult spawnHologram(@Nonnull World world,
                                         @Nonnull Store<EntityStore> entityStore,
                                         long tagId,
                                         @Nonnull String text,
                                         double x,
                                         double y,
                                         double z) {
        try {
            Holder<EntityStore> holder = EntityStore.REGISTRY.newHolder();
            ProjectileComponent projectile = new ProjectileComponent("Projectile");
            holder.putComponent(ProjectileComponent.getComponentType(), projectile);
            holder.putComponent(TransformComponent.getComponentType(),
                    new TransformComponent(new Vector3d(x, y, z), new Rotation3f(0.0f, 0.0f, 0.0f)));
            UUID uuid = UUID.randomUUID();
            holder.putComponent(UUIDComponent.getComponentType(), new UUIDComponent(uuid));
            if (projectile.getProjectile() == null) {
                projectile.initialize();
            }
            holder.addComponent(NetworkId.getComponentType(),
                    new NetworkId(entityStore.getExternalData().takeNextNetworkId()));
            holder.addComponent(Nameplate.getComponentType(), new Nameplate(text));
            Ref<EntityStore> ref = entityStore.addEntity(holder, AddReason.SPAWN);
            holograms.put(tagId, ref);
            return new HologramResult(true, uuid, null);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[set_voxel_tag] hologram spawn failed", t);
            return new HologramResult(false, null, t.getMessage());
        }
    }

    @Nonnull
    private static String[] prepend(@Nonnull String first, @Nonnull String[] rest) {
        String[] out = new String[rest.length + 1];
        out[0] = first;
        System.arraycopy(rest, 0, out, 1, rest.length);
        return out;
    }

    @Nonnull
    private static String normalizeText(@Nonnull String text) {
        return text.replace('\r', ' ').replace('\n', ' ').trim();
    }

    @Nonnull
    private static String normalizeKind(@Nonnull String kind) {
        String cleaned = kind.trim().toLowerCase().replaceAll("[^a-z0-9_\\-]", "_");
        if (cleaned.isBlank()) return "note";
        return cleaned.length() > 32 ? cleaned.substring(0, 32) : cleaned;
    }

    private static boolean hasNumber(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object value = args.get(key);
        return value instanceof Number || value instanceof String;
    }

    private static int clampOffset(int value) {
        if (value > MAX_OFFSET) return MAX_OFFSET;
        if (value < -MAX_OFFSET) return -MAX_OFFSET;
        return value;
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static boolean boolArg(@Nonnull Map<String, Object> args, @Nonnull String key, boolean fallback) {
        Object v = args.get(key);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s);
        return fallback;
    }

    @Nonnull
    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key, @Nonnull String fallback) {
        Object v = args.get(key);
        return v instanceof String s ? s : fallback;
    }

    @Nonnull
    private static String q(@Nullable String value) {
        return Json.escape(value == null ? "" : value);
    }

    private record MarkerResult(boolean placed, @Nullable String block, @Nullable String error) {
        static MarkerResult skipped() { return new MarkerResult(false, null, null); }
    }

    private record HologramResult(boolean spawned, @Nullable UUID uuid, @Nullable String error) {
        static HologramResult skipped() { return new HologramResult(false, null, null); }
    }
}
