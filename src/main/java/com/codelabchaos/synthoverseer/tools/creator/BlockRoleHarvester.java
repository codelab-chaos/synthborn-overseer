package com.codelabchaos.synthoverseer.tools.creator;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Pure classifier that buckets a flat set of Hytale block ids into the structural role
 * catalog the LLM uses for building authoring (Story 4.10).
 *
 * <h2>Why this is a separate class from {@link BlockRoleCatalog}</h2>
 *
 * The catalog owns persistence, immutability, and the LLM-facing API. The harvester owns
 * the heuristic rules — they're substantial enough on their own to deserve isolation,
 * unit-testable without any Hytale runtime classes loaded (the input is just
 * {@code Collection<String>}), and the rules will need iteration as the game ships new
 * blocks. Keeping classification separate from storage means we can rewrite the rules
 * without touching the catalog API.
 *
 * <h2>The heuristics</h2>
 *
 * Each rule is a regex against the block id. Order matters — a block is assigned to the
 * first matching role only, so the rules are ordered most-specific to least-specific. The
 * default order is:
 *
 * <ol>
 *   <li>Doors and windows (specific furniture names with State_Definitions suffix excluded).</li>
 *   <li>Roofs (cloth roofs, wood roofs).</li>
 *   <li>Decorative furniture (lights, storage, seating, beds, ladders).</li>
 *   <li>Walls (rock, wood trunks, planks, beams). Pulls many ids; deliberately broad so
 *       the LLM has variety to riff on.</li>
 *   <li>Floor (a curated subset of walls + soft floors like wool blocks, soils).</li>
 * </ol>
 *
 * The same id can land in {@code wall_blocks} AND {@code floor_blocks} — many materials
 * work as both. We dedupe per-bucket but allow cross-bucket overlap.
 *
 * <h2>Exclusions</h2>
 *
 * The harvester filters out generated / pseudo ids the prefab index revealed:
 * names starting with {@code *} (state-machine variants), names containing
 * {@code _State_Definitions_} (per-state ids), debug / build / editor blocks, and the
 * {@code Empty} sentinel. These would never function as authored blocks even if they
 * appear in {@code BlockType.getAssetMap()}.
 *
 * <h2>Caps</h2>
 *
 * Each bucket is capped at {@link #BUCKET_CAP} to keep {@code list_block_roles} output
 * focused; the cap is generous enough that aesthetic variety is preserved.
 */
public final class BlockRoleHarvester {

    public static final int BUCKET_CAP = 60;

    /** Block ids matching any of these patterns are dropped before classification. */
    private static final List<Pattern> EXCLUDE_PATTERNS = List.of(
            Pattern.compile("^\\*"),                   // state-variant pseudo ids
            Pattern.compile("_State_Definitions_"),    // per-state ids
            Pattern.compile("(?i)^(Empty|Block_Spawner_Block|Editor_Block|Build_)"),
            Pattern.compile("(?i)^(Debug|_Debug)"),
            Pattern.compile("_Stairs(_|$)"),           // not standalone-placeable as walls
            Pattern.compile("_Stalactite_|_Icicle"),   // formations, not authored blocks
            Pattern.compile("_Cobble_Wall(_|$)"),      // partial blocks
            Pattern.compile("_Fence_(Gate|Platform|Cross_Junction|T_Junction)(_|$)")
    );

    /**
     * Ordered list of (role, pattern) rules. A block id is matched against rules in order;
     * the first matching role wins. Stop after the first match to avoid double-classifying.
     */
    private static final List<RoleRule> RULES = List.of(
            // Doors first — Furniture_*_Door is very specific.
            new RoleRule("door_blocks", Pattern.compile("^Furniture_.*_Door(?:_.*)?$")),
            // Windows — Furniture_*_Window.
            new RoleRule("window_blocks", Pattern.compile("^Furniture_.*_Window(?:_.*)?$")),
            // Roofs — Cloth_Roof_* and Wood_*_Roof*.
            new RoleRule("roof_blocks", Pattern.compile("^(Cloth_Roof_|Wood_.*_Roof).*")),
            // Plain fence blocks. Gates/junction/platform variants are excluded above.
            new RoleRule("fence_blocks", Pattern.compile("^Wood_[A-Za-z0-9]+_Fence$")),
            // Decorative furniture — lights, storage, seating, beds, ladders, etc.
            new RoleRule("decorative_blocks", Pattern.compile(
                    "^Furniture_.*_(Candle|Brazier|Lantern|Chest|Bookcase|Bed|Shelf|Table|Stool|Ladder|Counter|Barrel|Crate|Coffin|Wardrobe|Bench|Platform)(?:_.*)?$")),
            // Walls — rock variants, wood trunks/planks/beams. Broad.
            new RoleRule("wall_blocks", Pattern.compile(
                    "^Rock_[A-Za-z0-9_]+(?<!_Stalactite)$|^Wood_[A-Za-z0-9_]+_(Trunk|Planks|Beam)(?:_Half)?$")),
            // Floor — wool blocks + soils (separate role; same id can appear in walls too).
            new RoleRule("floor_blocks", Pattern.compile(
                    "^Cloth_Block_Wool_|^Soil_(Sand|Pebbles|Gravel|Dirt)(?:_[A-Za-z]+)?$"))
    );

    private record RoleRule(String role, Pattern pattern) {}

    private BlockRoleHarvester() {}

    /**
     * Classify a flat set of block ids into the role catalog. Order of ids in the input is
     * not preserved; output ids per bucket are sorted alphabetically so two harvest runs
     * over the same registry produce identical output (deterministic).
     *
     * @param blockIds every block id from {@code BlockType.getAssetMap().getAssetMap().keySet()}
     * @return ordered role → list-of-ids map. Empty roles ARE included with empty lists so the
     *         caller can tell harvest ran (vs. an empty catalog from a load failure).
     */
    @Nonnull
    public static Map<String, List<String>> harvest(@Nonnull Collection<String> blockIds) {
        // Initialise every known role with an empty list so the output shape is stable even
        // when nothing matched a particular bucket.
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (RoleRule rule : RULES) {
            out.putIfAbsent(rule.role, new ArrayList<>());
        }

        for (String id : blockIds) {
            if (id == null || id.isEmpty()) continue;
            if (isExcluded(id)) continue;
            // Walls + floor often share materials. Apply both rules independently rather than
            // first-match-wins for those two, so a block like Rock_Stone lands in walls AND
            // can land in floor too via the second pass below. Doors/windows/roof/decor are
            // single-bucket via first-match.
            boolean classified = false;
            for (RoleRule rule : RULES) {
                if (rule.role.equals("floor_blocks")) continue; // second pass handles this
                if (rule.pattern.matcher(id).find()) {
                    out.get(rule.role).add(id);
                    classified = true;
                    break;
                }
            }
            // Second pass: cross-bucket allowances. Wall ids that also work as floor get
            // added to floor without preventing classification above.
            if (classified) {
                // Only Rock_* and Wood_*_Planks* are sane as floor too.
                if (id.startsWith("Rock_") && !id.contains("_Brick_Pillar")
                        && !id.contains("_Brick_Decorative") && !id.contains("_Ornate")) {
                    out.get("floor_blocks").add(id);
                } else if (id.matches("^Wood_[A-Za-z0-9_]+_Planks(?:_Half)?$")) {
                    out.get("floor_blocks").add(id);
                }
            } else {
                // Run only the floor rule on unclassified ids — picks up wool + soils.
                for (RoleRule rule : RULES) {
                    if (!rule.role.equals("floor_blocks")) continue;
                    if (rule.pattern.matcher(id).find()) {
                        out.get(rule.role).add(id);
                    }
                }
            }
        }

        // Sort + cap each bucket for stable, bounded output.
        Map<String, List<String>> sized = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : out.entrySet()) {
            List<String> ids = e.getValue();
            Collections.sort(ids);
            if (ids.size() > BUCKET_CAP) {
                ids = new ArrayList<>(ids.subList(0, BUCKET_CAP));
            }
            sized.put(e.getKey(), List.copyOf(ids));
        }
        return Collections.unmodifiableMap(sized);
    }

    static boolean isExcluded(@Nonnull String id) {
        for (Pattern p : EXCLUDE_PATTERNS) {
            if (p.matcher(id).find()) return true;
        }
        return false;
    }
}
