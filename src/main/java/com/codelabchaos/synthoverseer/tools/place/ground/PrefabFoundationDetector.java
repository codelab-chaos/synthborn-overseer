package com.codelabchaos.synthoverseer.tools.place.ground;

import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.prefab.selection.standard.BlockSelection;
import org.joml.Vector3i;

import javax.annotation.Nonnull;

/**
 * Detect the "buried foundation" depth of a Hytale-shipped prefab — how many contiguous
 * bottom layers of the prefab are made of ground-like material (rock / soil / sand / rubble)
 * and therefore meant to sit BELOW ground level rather than ON it.
 *
 * <p>Used by {@code place_prefab} as the default {@code bury_depth} when the caller doesn't
 * supply one explicitly. Picks the cheapest reasonable answer to "the prefab has a chunk of
 * ground beneath it — by how much should we sink the anchor?"
 *
 * <h2>Algorithm</h2>
 *
 * <ol>
 *   <li>Read the selection's bbox via {@link BlockSelection#getSelectionMin}/{@code getSelectionMax}.</li>
 *   <li>Walk up from the minimum Y, inspecting up to {@link #MAX_LAYERS_CHECKED} layers.</li>
 *   <li>For each layer, count blocks in the bbox at that Y. Classify each as either
 *       ground-like (name starts with a {@link #GROUND_PREFIXES} entry) or structural.</li>
 *   <li>A layer is a "foundation layer" when at least {@link #FOUNDATION_FRACTION} of its
 *       non-air blocks are ground-like AND the layer has at least 1 non-air block.</li>
 *   <li>Stop at the first non-foundation layer. Return the count of contiguous foundation
 *       layers from the bottom.</li>
 * </ol>
 *
 * <p>Returns {@code 0} for prefabs whose bottom layer is structural (a cottage's wooden
 * floor, an iron door, a furniture cluster) — those want their bbox bottom AT ground level,
 * not buried.
 *
 * <h2>Known limitations</h2>
 *
 * <ul>
 *   <li>Mis-classifies a stone cottage's first wall course as foundation. Acceptable cost —
 *       the caller can override with an explicit {@code bury_depth} arg. Most cottages have
 *       a wood floor on top of a stone course, which lands at depth 1 anyway and looks
 *       fine half-buried.</li>
 *   <li>Cave formations / dungeons with mixed-material bases get analyzed honestly — if the
 *       bottom layer is half stone, half air, we count the non-air majority.</li>
 *   <li>Cap at {@link #MAX_LAYERS_CHECKED} = 5 to bound the world-thread cost.</li>
 * </ul>
 */
public final class PrefabFoundationDetector {

    /** Max foundation depth we'll auto-detect. Hytale's typical buried base is 1-3. */
    public static final int MAX_LAYERS_CHECKED = 5;

    /** A layer counts as foundation when this fraction of its non-air cells are ground-like. */
    private static final double FOUNDATION_FRACTION = 0.70;

    /**
     * Block name prefixes treated as ground-like. Hytale convention is structural prefixes
     * for materials: {@code Rock_*}, {@code Rubble_*}, {@code Soil_*}, {@code Sand_*},
     * {@code Dirt_*}. {@code Ore_*} included because ore-bearing rocks under a prefab are
     * almost always a foundation chunk pulled with the prefab during authoring.
     */
    private static final String[] GROUND_PREFIXES = {
            "Rock_", "Rubble_", "Soil_", "Sand_", "Dirt_", "Ore_", "Clay_", "Gravel_"
    };

    private PrefabFoundationDetector() {}

    /**
     * Inspect the selection's bottom layers. Must run on the world thread (uses
     * {@code BlockSelection.getBlockAtWorldPos}).
     *
     * @return depth in blocks, 0..{@value #MAX_LAYERS_CHECKED}.
     */
    public static int detect(@Nonnull BlockSelection selection, @Nonnull BlockNameRegistry names) {
        if (!selection.hasSelectionBounds()) return 0;
        Vector3i mn = selection.getSelectionMin();
        Vector3i mx = selection.getSelectionMax();
        if (mn == null || mx == null) return 0;

        int height = mx.y - mn.y + 1;
        int layersToCheck = Math.min(MAX_LAYERS_CHECKED, height);
        int foundationDepth = 0;

        for (int dy = 0; dy < layersToCheck; dy++) {
            int y = mn.y + dy;
            int nonAir = 0;
            int groundLike = 0;
            for (int x = mn.x; x <= mx.x; x++) {
                for (int z = mn.z; z <= mx.z; z++) {
                    int id;
                    try {
                        id = selection.getBlockAtWorldPos(x, y, z);
                    } catch (Throwable t) {
                        // A throw on a single cell shouldn't poison the layer classification.
                        continue;
                    }
                    if (id == BlockType.EMPTY_ID) continue;
                    nonAir++;
                    String name = names.name(id);
                    if (isGroundLike(name)) groundLike++;
                }
            }
            if (nonAir == 0) {
                // Layer is entirely air (a hollow layer between foundation and structure?).
                // Stop counting — anything above isn't a contiguous foundation.
                break;
            }
            double fraction = (double) groundLike / nonAir;
            if (fraction < FOUNDATION_FRACTION) {
                break;
            }
            foundationDepth++;
        }

        return foundationDepth;
    }

    /** True if the block name starts with any of {@link #GROUND_PREFIXES}. */
    static boolean isGroundLike(@Nonnull String blockName) {
        for (String prefix : GROUND_PREFIXES) {
            if (blockName.startsWith(prefix)) return true;
        }
        return false;
    }
}
