package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.llm.Json;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Operator overrides for the auto-harvested block role catalog (Story 4.10). Loaded from
 * {@code <save>/mods/synthoverseer/block_roles_overrides.json}; merged on top of the
 * harvester's output by {@link BlockRoleCatalog#harvest}.
 *
 * <h2>File shape</h2>
 *
 * <pre>{@code
 * {
 *   "version": 1,
 *   "add": {
 *     "wall_blocks": ["Custom_Block_From_My_Mod", "Rock_Special"],
 *     "decorative_blocks": ["Furniture_My_Lamp"]
 *   },
 *   "remove": {
 *     "wall_blocks": ["Rock_Bedrock"],
 *     "decorative_blocks": ["Furniture_Goblin_Chest_Small"]
 *   }
 * }
 * }</pre>
 *
 * Both sections are optional. {@code add} injects ids into the bucket (deduped); {@code remove}
 * strips them. Order is: harvest → strip {@code remove} → append {@code add} → cap (the catalog
 * applies the {@link BlockRoleHarvester#BUCKET_CAP} after the merge).
 *
 * <h2>Why this is a separate file</h2>
 *
 * The auto-harvested catalog is regenerated every plugin boot from the live
 * {@code BlockType.getAssetMap()}. The operator's hand-edits would be wiped on every Hytale
 * update if they lived in the same file. Keeping overrides in a sibling sidecar means
 * "what I picked" survives game updates and the harvester rules can evolve.
 *
 * <p>Loading failures degrade silently to an empty overrides object — a typo in the file
 * shouldn't block plugin start. The original is left on disk for the operator to fix.
 */
public final class BlockRoleOverrides {

    private static final Logger LOG = Logger.getLogger(BlockRoleOverrides.class.getName());
    private static final String FILE_NAME = "block_roles_overrides.json";

    /** Empty overrides — a no-op. Used as the fallback when the file is absent or malformed. */
    public static final BlockRoleOverrides EMPTY =
            new BlockRoleOverrides(Map.of(), Map.of());

    private final Map<String, List<String>> add;
    private final Map<String, List<String>> remove;

    private BlockRoleOverrides(@Nonnull Map<String, List<String>> add,
                               @Nonnull Map<String, List<String>> remove) {
        this.add = Collections.unmodifiableMap(add);
        this.remove = Collections.unmodifiableMap(remove);
    }

    /**
     * Load from {@code <synthoverseerDir>/block_roles_overrides.json}. Missing file →
     * {@link #EMPTY}; malformed file → {@link #EMPTY} + a WARN log (operator can recover).
     */
    @Nonnull
    public static BlockRoleOverrides load(@Nonnull Path synthoverseerDir) {
        Path file = synthoverseerDir.resolve(FILE_NAME);
        if (!Files.isRegularFile(file)) return EMPTY;
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            Object root = Json.parse(json);
            if (!(root instanceof Map<?, ?> rootObj)) {
                LOG.warning("[block-roles-overrides] root is not a JSON object at " + file
                        + " — ignoring");
                return EMPTY;
            }
            Map<String, List<String>> addMap = extractRoleMap(rootObj.get("add"));
            Map<String, List<String>> removeMap = extractRoleMap(rootObj.get("remove"));
            int addCount = addMap.values().stream().mapToInt(List::size).sum();
            int removeCount = removeMap.values().stream().mapToInt(List::size).sum();
            LOG.info("[block-roles-overrides] loaded from " + file
                    + " — add=" + addCount + " remove=" + removeCount);
            return new BlockRoleOverrides(addMap, removeMap);
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.WARNING, "[block-roles-overrides] failed to load " + file, e);
            return EMPTY;
        }
    }

    @Nonnull
    private static Map<String, List<String>> extractRoleMap(Object node) {
        if (!(node instanceof Map<?, ?> obj)) return Map.of();
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : obj.entrySet()) {
            if (!(e.getKey() instanceof String role)) continue;
            if (!(e.getValue() instanceof List<?> raw)) continue;
            List<String> ids = new ArrayList<>(raw.size());
            for (Object item : raw) {
                if (item instanceof String s && !s.isBlank()) ids.add(s.trim());
            }
            if (!ids.isEmpty()) out.put(role, List.copyOf(ids));
        }
        return out;
    }

    /** Ids to inject into each role bucket. Immutable. */
    @Nonnull
    public Map<String, List<String>> add() {
        return add;
    }

    /** Ids to strip from each role bucket. Immutable. */
    @Nonnull
    public Map<String, List<String>> remove() {
        return remove;
    }

    /** True when both {@code add} and {@code remove} are empty — caller can skip merge work. */
    public boolean isEmpty() {
        return add.isEmpty() && remove.isEmpty();
    }
}
