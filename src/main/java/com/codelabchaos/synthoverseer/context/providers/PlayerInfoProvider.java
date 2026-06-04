package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextSegment;
import com.codelabchaos.synthoverseer.context.PromptTemplate;
import com.codelabchaos.synthoverseer.input.PlayerLookTracker;
import com.codelabchaos.synthoverseer.tools.place.ground.GazeRaycast;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.math.vector.Rotation3f;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Ships-on context provider. Reads the player's username, current world name, position,
 * and inventory snapshot (held item, hotbar, armor, tools, utility, backpack). Renders
 * them through {@code resources/synthoverseer/prompts/player-info.json}.
 *
 * <p>Provider id: {@code player-info}. Default-enabled. Disable with
 * {@code overseer.context.player-info.enabled=false}.
 *
 * <h2>Why inventory in the always-on context</h2>
 *
 * "What do I have?" / "what can I craft?" / "do I have a pickaxe?" are the most common
 * player-assistant questions. Surfacing the inventory here means the LLM answers in one
 * round-trip instead of needing a tool call every time. Cost is ~200-400 bytes per prompt
 * — well under the value provided.
 *
 * <h2>Inventory data shape</h2>
 *
 * Each section is collapsed into a comma-separated, alphabetised, deduped+counted summary:
 * <pre>
 *   held: Tool_Hatchet_Crude
 *   hotbar: Tool_Hatchet_Crude, Tool_Pickaxe_Crude, Wood_Trunk_Oak×12, Ingredient_Fibre×4
 *   armor: (empty)
 *   tools: Tool_Hatchet_Crude
 *   utility: (empty)
 *   backpack: Rubble_Stone×24, Wood_Sticks×9
 * </pre>
 *
 * <h2>What's NOT surfaced (deferred)</h2>
 *
 * <ul>
 *   <li><b>Biome</b> — {@code WorldMapTracker.getCurrentBiomeName()} exists but the
 *       per-player accessor isn't in the public modder surface we've javap'd. Filed as
 *       a research follow-up.</li>
 *   <li><b>Vitals + buffs</b> — Hytale's stat system surfaces as wire-typed
 *       {@code EntityStatsUpdate} packets; the server-side reader component isn't in the
 *       extracted SDK reference. Filed as research follow-up.</li>
 * </ul>
 */
public final class PlayerInfoProvider implements ContextProvider {

    private static final Logger LOG = Logger.getLogger(PlayerInfoProvider.class.getName());

    public static final String NAME = "player-info";
    private static final String TEMPLATE_RESOURCE = "/synthoverseer/prompts/player-info.json";

    private static final String EMPTY_SECTION = "(empty)";
    private static final String UNAVAILABLE_SECTION = "(unavailable)";

    /**
     * Default max distance for the gaze raycast. The ray bails on first hit so this is only
     * the cost when the player is staring into open sky — and even then it's voxel-stepped
     * at 0.5/block so a 1000-block worst case is ~2000 chunk-lookups, all O(1).
     */
    private static final int DEFAULT_GAZE_MAX_DISTANCE = 128;

    /**
     * Lateral offset for the stereo eye raycasts. Each eye is offset by this amount along
     * the player's right vector, so left + right are {@code 2 * EYE_SEPARATION = 1.0}
     * block apart — roughly the spacing of human eyes scaled to voxel world. Difference
     * between left/right hits = depth/edge information for the LLM.
     */
    private static final double EYE_SEPARATION = 0.5;

    private final PromptTemplate template;
    private final PlayerLookTracker lookTracker;
    /** Block-id → name resolver shared across gather() calls. */
    private final BlockNameRegistry blockNames = new BlockNameRegistry();

    public PlayerInfoProvider(@Nonnull PlayerLookTracker lookTracker) {
        this.template = PromptTemplate.fromResource(TEMPLATE_RESOURCE);
        this.lookTracker = lookTracker;
    }

    @Override
    @Nonnull
    public String name() {
        return NAME;
    }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isContextProviderEnabled(NAME, true);
    }

    @Override
    @Nullable
    public ContextSegment gather(@Nullable Ref<EntityStore> playerEntity, @Nonnull Store<EntityStore> store) {
        // Player-specific provider: skip when there's no player (RCON, console, ambient).
        if (playerEntity == null) return null;
        PlayerRef playerRef = store.getComponent(playerEntity, PlayerRef.getComponentType());
        TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
        if (playerRef == null || transform == null) {
            return null;
        }

        World world = store.getExternalData().getWorld();
        String worldName = world.getName();
        Vector3d pos = transform.getPosition();
        PlayerLookTracker.Snapshot lookSnapshot = lookTracker.snapshot(playerRef, transform.getRotation());
        Rotation3f rotation = lookSnapshot == null ? null : lookSnapshot.rotation();

        Map<String, Object> values = new HashMap<>();
        values.put("name", playerRef.getUsername());
        values.put("world", worldName);
        values.put("x", String.format("%.1f", pos.x));
        values.put("y", String.format("%.1f", pos.y));
        values.put("z", String.format("%.1f", pos.z));
        values.put("feet_block", blockAt(world, floor(pos.x), floor(pos.y), floor(pos.z)));
        values.put("standing_on", blockAt(world, floor(pos.x), floor(pos.y) - 1, floor(pos.z)));
        // Stereo eyes + facing direction. Replaces the old single 'gaze' field with:
        // yaw/pitch numbers, forward unit vector, plus separate left-eye and right-eye
        // raycast results. The LLM uses these for "this/that" referent resolution and
        // depth/edge detection (different left vs right hits → there's an edge there).
        LookingState looking = computeLooking(world, pos, rotation);
        values.put("yaw", looking.yawStr);
        values.put("pitch", looking.pitchStr);
        values.put("look_source", lookSource(lookSnapshot));
        values.put("fwd_vec", looking.fwdVecStr);
        values.put("look_target", looking.targetStr);
        if (lookSnapshot != null) {
            LOG.info("[player-info] look source=" + lookSnapshot.source()
                    + " ageMs=" + lookSnapshot.ageMillis()
                    + " yaw=" + looking.yawStr
                    + " pitch=" + looking.pitchStr
                    + " target=" + looking.targetStr);
        }

        // Inventory snapshot — one line per section. Each is best-effort: a missing
        // component or read throw shows up as "(unavailable)" so a single bad section
        // doesn't poison the rest of the player-info context.
        values.put("held", summariseHeld(playerEntity, store));
        values.put("hotbar", summariseSection(playerEntity, store, InventoryComponent.HOTBAR_SECTION_ID));
        values.put("armor", summariseSection(playerEntity, store, InventoryComponent.ARMOR_SECTION_ID));
        values.put("tools", summariseSection(playerEntity, store, InventoryComponent.TOOLS_SECTION_ID));
        values.put("utility", summariseSection(playerEntity, store, InventoryComponent.UTILITY_SECTION_ID));
        values.put("storage", summariseSection(playerEntity, store, InventoryComponent.STORAGE_SECTION_ID));
        values.put("backpack", summariseSection(playerEntity, store, InventoryComponent.BACKPACK_SECTION_ID));

        return new ContextSegment(NAME, template.render(values));
    }

    /**
     * Pre-rendered strings for the five "looking" placeholders in the player-info
     * template. Compact + immutable so the {@link #gather} method just stuffs them into
     * the values map.
     */
    private record LookingState(
            @Nonnull String yawStr,
            @Nonnull String pitchStr,
            @Nonnull String fwdVecStr,
            @Nonnull String targetStr) {}

    @Nonnull
    private static String lookSource(@Nullable PlayerLookTracker.Snapshot snapshot) {
        if (snapshot == null) return "unavailable";
        if (snapshot.fromClientMovement()) {
            return "client_movement cache, age " + snapshot.ageMillis() + " ms";
        }
        return snapshot.source() + " fallback; pitch may be body-level only";
    }

    /**
     * Compute yaw/pitch/forward-vector plus stereo (left/right) eye raycasts. The two
     * eyes are 1 voxel apart laterally — offset from the player center along their right
     * vector — so the LLM gets a depth cue: same hit at same distance = flat surface,
     * different distances = edge/corner, different blocks = boundary.
     */
    @Nonnull
    private LookingState computeLooking(@Nonnull World world, @Nonnull Vector3d pos, @Nullable Rotation3f rotation) {
        if (rotation == null) {
            return new LookingState(UNAVAILABLE_SECTION, UNAVAILABLE_SECTION,
                    UNAVAILABLE_SECTION, UNAVAILABLE_SECTION);
        }
        double yawDeg = rotation.yaw();
        double pitchDeg = rotation.pitch();
        double yawRad = Math.toRadians(yawDeg);
        double pitchRad = Math.toRadians(pitchDeg);
        double cosY = Math.cos(yawRad);
        double sinY = Math.sin(yawRad);
        double cosP = Math.cos(pitchRad);
        double sinP = Math.sin(pitchRad);

        // Forward unit vector — matches SurroundingsTool / SphereLidar convention:
        // yaw=0 looks along -z (north); +x = east; +y = up.
        double fwdX = -sinY * cosP;
        double fwdY = sinP;
        double fwdZ = -cosY * cosP;

        // Right vector: perpendicular to forward in the horizontal plane. At yaw=0 right
        // is +x (east); at yaw=90 (facing east) right is +z (south).
        // Eye level = feet + 1.6 (head height). Left/right eyes offset by
        // ±EYE_SEPARATION along the right vector.
        double eyeY = pos.y + 1.6;
        Vector3d centerEye = new Vector3d(pos.x, eyeY, pos.z);

        String yawStr = String.format(java.util.Locale.ROOT, "%.1f", yawDeg);
        String pitchStr = String.format(java.util.Locale.ROOT, "%.1f", pitchDeg);
        String fwdVecStr = String.format(java.util.Locale.ROOT,
                "dx=%.2f, dy=%.2f, dz=%.2f", fwdX, fwdY, fwdZ);
        String targetStr = castEyeRay(world, centerEye, rotation, fwdX, fwdY, fwdZ);

        return new LookingState(yawStr, pitchStr, fwdVecStr, targetStr);
    }

    /** Cast one eye's ray and render its result string. */
    @Nonnull
    private String castEyeRay(@Nonnull World world,
                              @Nonnull Vector3d eye,
                              @Nonnull Rotation3f rotation,
                              double fwdX,
                              double fwdY,
                              double fwdZ) {
        try {
            GazeRaycast.Hit hit = GazeRaycast.firstHit(world, eye, rotation, DEFAULT_GAZE_MAX_DISTANCE, blockNames);
            if (hit == null) {
                int endX = floor(eye.x + fwdX * DEFAULT_GAZE_MAX_DISTANCE);
                int endY = floor(eye.y + fwdY * DEFAULT_GAZE_MAX_DISTANCE);
                int endZ = floor(eye.z + fwdZ * DEFAULT_GAZE_MAX_DISTANCE);
                return "empty air toward approx (" + endX + ", " + endY + ", " + endZ
                        + "), no solid target within " + DEFAULT_GAZE_MAX_DISTANCE + " blocks";
            }
            return String.format(java.util.Locale.ROOT,
                    "%s at (%d, %d, %d), %.1f blocks away",
                    hit.blockName(), hit.x(), hit.y(), hit.z(), hit.distance());
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[player-info] eye raycast failed", t);
            return UNAVAILABLE_SECTION;
        }
    }

    @Nonnull
    private String blockAt(@Nonnull World world, int x, int y, int z) {
        if (y < 0 || y > 255) return "world_edge at (" + x + ", " + y + ", " + z + ")";
        try {
            WorldChunk chunk = world.getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(x, z));
            if (chunk == null) return "unloaded at (" + x + ", " + y + ", " + z + ")";
            int id = chunk.getBlock(x & 31, y, z & 31);
            String name = id == BlockType.EMPTY_ID ? "air" : blockNames.name(id);
            return name + " at (" + x + ", " + y + ", " + z + ")";
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[player-info] blockAt failed", t);
            return UNAVAILABLE_SECTION;
        }
    }

    private static int floor(double v) {
        return (int) Math.floor(v);
    }

    /**
     * Summarise the player's currently held item. Reads the hotbar component's active slot;
     * falls back to "(empty)" if nothing's selected or the slot is empty. "(unavailable)"
     * on any SDK throw.
     */
    @Nonnull
    private static String summariseHeld(@Nonnull Ref<EntityStore> playerEntity,
                                        @Nonnull Store<EntityStore> store) {
        try {
            ComponentType<EntityStore, ? extends InventoryComponent> hotbarType =
                    InventoryComponent.getComponentTypeById(InventoryComponent.HOTBAR_SECTION_ID);
            if (hotbarType == null) return UNAVAILABLE_SECTION;
            InventoryComponent hotbar = store.getComponent(playerEntity, hotbarType);
            if (hotbar == null) return EMPTY_SECTION;
            ItemContainer container = hotbar.getInventory();
            if (container == null) return EMPTY_SECTION;
            if (!(hotbar instanceof com.hypixel.hytale.server.core.inventory.ActiveSlotInventoryComponent active)) {
                return UNAVAILABLE_SECTION;
            }
            ItemStack stack = active.getActiveItem();
            return formatStack(stack);
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[player-info] held-item read failed", t);
            return UNAVAILABLE_SECTION;
        }
    }

    /**
     * Format a section's contents as a comma-separated, sorted, deduped+counted list.
     * Empty/missing → "(empty)"; SDK throws → "(unavailable)".
     */
    @Nonnull
    private static String summariseSection(@Nonnull Ref<EntityStore> playerEntity,
                                           @Nonnull Store<EntityStore> store,
                                           int sectionId) {
        try {
            ComponentType<EntityStore, ? extends InventoryComponent> type =
                    InventoryComponent.getComponentTypeById(sectionId);
            if (type == null) return UNAVAILABLE_SECTION;
            InventoryComponent component = store.getComponent(playerEntity, type);
            if (component == null) return EMPTY_SECTION;
            ItemContainer container = component.getInventory();
            if (container == null) return EMPTY_SECTION;

            // Collect non-empty stacks into id → quantity. TreeMap so output is alphabetical
            // and stable across calls (LLM caches better, diffs are obvious).
            Map<String, Integer> counts = new TreeMap<>();
            List<String> errors = new ArrayList<>(0);
            short capacity = container.getCapacity();
            for (short slot = 0; slot < capacity; slot++) {
                try {
                    ItemStack stack = container.getItemStack(slot);
                    if (stack == null) continue;
                    String id = stack.getItemId();
                    if (id == null || id.isEmpty()) continue;
                    int qty = stack.getQuantity();
                    if (qty <= 0) continue;
                    counts.merge(id, qty, Integer::sum);
                } catch (Throwable t) {
                    errors.add("slot " + slot);
                }
            }
            if (!errors.isEmpty()) {
                LOG.fine("[player-info] section " + sectionId + " had slot read errors: " + errors);
            }
            if (counts.isEmpty()) return EMPTY_SECTION;
            return joinCounts(counts);
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[player-info] section " + sectionId + " read failed", t);
            return UNAVAILABLE_SECTION;
        }
    }

    @Nonnull
    private static String formatStack(@Nullable ItemStack stack) {
        if (stack == null) return EMPTY_SECTION;
        String id = stack.getItemId();
        if (id == null || id.isEmpty()) return EMPTY_SECTION;
        int qty = stack.getQuantity();
        if (qty <= 0) return EMPTY_SECTION;
        return qty == 1 ? id : id + "×" + qty;
    }

    @Nonnull
    private static String joinCounts(@Nonnull Map<String, Integer> counts) {
        StringBuilder b = new StringBuilder(counts.size() * 24);
        boolean first = true;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (!first) b.append(", ");
            first = false;
            if (e.getValue() == 1) {
                b.append(e.getKey());
            } else {
                b.append(e.getKey()).append('×').append(e.getValue());
            }
        }
        return b.toString();
    }
}
