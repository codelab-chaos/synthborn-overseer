package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.input.PlayerLookTracker;
import com.codelabchaos.synthoverseer.tools.creator.PrefabHelper;
import com.codelabchaos.synthoverseer.tools.place.BlockSnapshots;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.codelabchaos.synthoverseer.tools.place.ground.GazeRaycast;
import com.codelabchaos.synthoverseer.tools.procbuild.HousePlan;
import com.codelabchaos.synthoverseer.tools.procbuild.ProceduralHouseBuilder;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractWorldCommand;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;
import org.joml.Vector3i;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.awt.Color;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Experimental dev-only spike command for the procedural house builder.
 *
 * <p>Usage: {@code /os-house}. The command raycasts to the ground the player is looking at,
 * centers a fixed 7x7 cottage there, and places it through {@link PrefabHelper} so it joins
 * the normal BuilderTools undo path. The generator itself lives under {@code tools/procbuild}
 * and has no command/LLM dependencies.
 *
 * <p>This is intentionally not treated as a supported player-facing building feature. The
 * spike proved the ground-pick, journal/undo, and per-block rotation plumbing, but visual
 * house quality was poor enough that future building work should prefer prefab-derived
 * modules or curated native prefabs instead of hand-tuning this raw block generator.
 */
public final class OsHouseCommand extends AbstractWorldCommand {

    public static final String NAME = "os-house";
    private static final Logger LOG = Logger.getLogger(OsHouseCommand.class.getName());
    private static final int MAX_LOOK_DISTANCE = 80;

    private final SynthOverseerPlugin plugin;

    public OsHouseCommand(@Nonnull SynthOverseerPlugin plugin) {
        super(NAME, "Build a procedural cottage centered on the ground you are looking at");
        this.setAllowsExtraArguments(true);
        this.plugin = plugin;
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world,
                           @Nonnull Store<EntityStore> store) {
        if (!context.isPlayer()) {
            context.sendMessage(Message.raw("/os-house requires a player context.").color(Color.YELLOW));
            return;
        }
        Ref<EntityStore> playerEntity = context.senderAsPlayerRef();
        if (playerEntity == null || !playerEntity.isValid()) {
            context.sendMessage(Message.raw("Could not resolve player reference.").color(Color.RED));
            return;
        }
        if (isHelp(context)) {
            context.sendMessage(Message.raw("Usage: /os-house [north|south|east|west]. "
                    + "Builds a 7x7 cottage centered on the ground you are looking at.")
                    .color(Color.GRAY));
            return;
        }

        TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
        if (transform == null || transform.getPosition() == null || transform.getRotation() == null) {
            context.sendMessage(Message.raw("Player has no transform; cannot raycast look target.")
                    .color(Color.RED));
            return;
        }
        PlayerRef player = store.getComponent(playerEntity, PlayerRef.getComponentType());
        UUID uuid = player == null ? null : player.getUuid();
        if (uuid == null) {
            context.sendMessage(Message.raw("Player has no UUID; cannot journal placement.").color(Color.RED));
            return;
        }

        BlockNameRegistry names = new BlockNameRegistry();
        Vector3d pos = transform.getPosition();
        Vector3d eye = new Vector3d(pos.x, pos.y + 1.6, pos.z);
        PlayerLookTracker.Snapshot look = plugin.playerLookTracker().snapshot(player, transform.getRotation());
        Rotation3f lookRotation = look == null ? transform.getRotation() : look.rotation();
        LOG.info("[os-house] look source=" + (look == null ? "transform_component" : look.source())
                + " ageMs=" + (look == null ? -1 : look.ageMillis())
                + " yaw=" + String.format(java.util.Locale.ROOT, "%.1f", lookRotation.yaw())
                + " pitch=" + String.format(java.util.Locale.ROOT, "%.1f", lookRotation.pitch()));

        GazeRaycast.Hit hit = GazeRaycast.firstHit(world, eye, lookRotation, MAX_LOOK_DISTANCE, names);
        if (hit == null) {
            LOG.info("[os-house] no gaze hit eye=("
                    + String.format(java.util.Locale.ROOT, "%.2f", eye.x) + ","
                    + String.format(java.util.Locale.ROOT, "%.2f", eye.y) + ","
                    + String.format(java.util.Locale.ROOT, "%.2f", eye.z) + ")"
                    + " yaw=" + String.format(java.util.Locale.ROOT, "%.1f", lookRotation.yaw())
                    + " pitch=" + String.format(java.util.Locale.ROOT, "%.1f", lookRotation.pitch()));
            context.sendMessage(Message.raw("[/os-house] no solid look target within "
                    + MAX_LOOK_DISTANCE + " blocks. Look at the ground and retry.")
                    .color(Color.YELLOW));
            return;
        }

        Ground ground = findSupportGround(world, names, hit.x(), hit.y(), hit.z());
        if (ground == null) {
            context.sendMessage(Message.raw("[/os-house] looked at " + hit.blockName()
                    + " but could not find solid support ground below it.")
                    .color(Color.YELLOW));
            return;
        }

        LOG.info("[os-house] gaze hit block=" + hit.blockName()
                + " at=(" + hit.x() + "," + hit.y() + "," + hit.z() + ")"
                + " distance=" + String.format(java.util.Locale.ROOT, "%.1f", hit.distance()));

        HousePlan.Facing front = parseFront(context, lookRotation);
        HousePlan plan = new HousePlan(ground.x(), ground.y(), ground.z(), front,
                HousePlan.Palette.softwood());
        ProceduralHouseBuilder.Result house = ProceduralHouseBuilder.buildCottage(plan);
        PrefabHelper.BuildResult build = PrefabHelper.toBlockSelection(house.placements(),
                house.originX(), house.originY(), house.originZ());
        if (build.placedCount() == 0) {
            context.sendMessage(Message.raw("[/os-house] no blocks resolved; unknown="
                    + build.unknownIds()).color(Color.RED));
            return;
        }

        int volume = house.sizeX() * house.sizeY() * house.sizeZ();
        int[] snapshot = volume <= PlacementJournal.MAX_SNAPSHOT_VOLUME
                ? BlockSnapshots.capture(world, house.minX(), house.minY(), house.minZ(),
                        house.sizeX(), house.sizeY(), house.sizeZ())
                : null;

        try {
            build.selection().place(player, world,
                    new Vector3i(house.originX(), house.originY(), house.originZ()), null);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[os-house] BlockSelection.place failed", t);
            context.sendMessage(Message.raw("[/os-house] place failed: " + safe(t.getMessage()))
                    .color(Color.RED));
            return;
        }

        long journalId = plugin.placementJournal().append(uuid,
                "proc_house",
                "procedural_cottage",
                house.originX(), house.originY(), house.originZ(),
                new int[]{house.sizeX(), house.sizeY(), house.sizeZ()},
                house.minX(), house.minY(), house.minZ(),
                house.sizeX(), house.sizeY(), house.sizeZ(),
                snapshot);

        LOG.info("[os-house] by=" + safePlayer(player) + " center=("
                + ground.x() + "," + ground.y() + "," + ground.z() + ")"
                + " origin=(" + house.originX() + "," + house.originY() + "," + house.originZ() + ")"
                + " front=" + front.name().toLowerCase()
                + " blocks=" + build.placedCount()
                + " journal=" + journalId);
        context.sendMessage(Message.raw("[/os-house] built cottage #" + journalId
                + " centered at (" + ground.x() + "," + ground.y() + "," + ground.z() + ")"
                + " front=" + front.name().toLowerCase()
                + " door=(" + house.doorX() + "," + house.doorY() + "," + house.doorZ() + ")"
                + " step=(" + house.stepX() + "," + house.stepY() + "," + house.stepZ() + ").")
                .color(Color.GREEN));
    }

    @Nonnull
    private static HousePlan.Facing parseFront(@Nonnull CommandContext context,
                                               @Nonnull Rotation3f rotation) {
        String input = context.getInputString() == null ? "" : context.getInputString().trim();
        String[] parts = input.split("\\s+");
        if (parts.length >= 2) {
            return switch (parts[1].toLowerCase(java.util.Locale.ROOT)) {
                case "north", "n" -> HousePlan.Facing.NORTH;
                case "south", "s" -> HousePlan.Facing.SOUTH;
                case "east", "e" -> HousePlan.Facing.EAST;
                case "west", "w" -> HousePlan.Facing.WEST;
                default -> facingFromYaw(rotation.yaw());
            };
        }
        return facingFromYaw(rotation.yaw());
    }

    @Nonnull
    private static HousePlan.Facing facingFromYaw(float yaw) {
        double norm = ((yaw % 360) + 360) % 360;
        if (norm >= 45 && norm < 135) return HousePlan.Facing.EAST;
        if (norm >= 135 && norm < 225) return HousePlan.Facing.SOUTH;
        if (norm >= 225 && norm < 315) return HousePlan.Facing.WEST;
        return HousePlan.Facing.NORTH;
    }

    @Nullable
    private static Ground findSupportGround(@Nonnull World world,
                                            @Nonnull BlockNameRegistry names,
                                            int x, int y, int z) {
        for (int yy = Math.min(255, y); yy >= Math.max(0, y - 16); yy--) {
            int id = blockAt(world, x, yy, z);
            if (id == BlockType.EMPTY_ID || id == BlockType.UNKNOWN_ID) continue;
            String name = names.name(id);
            if (isNonSupport(name)) continue;
            return new Ground(x, yy, z);
        }
        return null;
    }

    private static boolean isNonSupport(@Nonnull String blockName) {
        return blockName.equals("BlockEntity")
                || blockName.startsWith("Plant_")
                || blockName.startsWith("Ingredient_")
                || blockName.startsWith("Flora_");
    }

    private static int blockAt(@Nonnull World world, int x, int y, int z) {
        try {
            WorldChunk chunk = world.getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(x, z));
            if (chunk == null) return BlockType.EMPTY_ID;
            return chunk.getBlock(x & 31, y, z & 31);
        } catch (Throwable t) {
            return BlockType.EMPTY_ID;
        }
    }

    private static boolean isHelp(@Nonnull CommandContext context) {
        String input = context.getInputString() == null ? "" : context.getInputString().trim();
        String[] parts = input.split("\\s+");
        return parts.length >= 2 && (parts[1].equalsIgnoreCase("help") || parts[1].equals("?"));
    }

    private static String safe(@Nullable String text) {
        return text == null ? "" : text;
    }

    private static String safePlayer(@Nullable PlayerRef player) {
        try {
            if (player != null && player.getUsername() != null) return player.getUsername();
        } catch (Throwable ignored) {
        }
        return "<player>";
    }

    private record Ground(int x, int y, int z) {}
}
