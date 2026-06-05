package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.llm.Json;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * In-memory catalog of structural role buckets ({@code wall_blocks}, {@code floor_blocks},
 * {@code roof_blocks}, {@code door_blocks}, {@code window_blocks}, {@code decorative_blocks}),
 * loaded once at plugin {@code setup()} from the bundled JSON resource at
 * {@code resources/synthoverseer/block_roles.json}.
 *
 * <h2>Why this exists (Story 4.2)</h2>
 *
 * Without it the LLM has two bad options when authoring a {@code BuildingSpec}: memorise
 * the 4,254 live block ids (won't fit a prompt) or have us pre-author one palette per
 * aesthetic (infinite work; styles are open-ended). The role catalog bridges the gap by
 * giving the LLM a small bucketed palette per structural slot — pick a wall block from
 * {@code wall_blocks} for a Tudor shed, etc. The LLM's cultural knowledge picks the
 * coherent id; the catalog guarantees the id is real and grid-aligned.
 *
 * <h2>File shape</h2>
 *
 * <pre>{@code
 * {
 *   "version": 1,
 *   "wall_blocks":      ["Rock_Stone", "Wood_Softwood_Planks", ...],
 *   "floor_blocks":     [...],
 *   "roof_blocks":      [...],
 *   "door_blocks":      [...],
 *   "window_blocks":    [...],
 *   "decorative_blocks":[...]
 * }
 * }</pre>
 *
 * Iteration order is preserved (we use a {@link LinkedHashMap}). Unknown roles are kept,
 * so an operator can add a custom bucket without changing this loader — the
 * {@code list_block_roles} tool will just surface it.
 *
 * <h2>Lifecycle</h2>
 *
 * Phase 1 (Story 4.2): seed file ships in the jar; this loader reads from the classpath.
 * Phase 2 (Story 4.10): auto-harvest from {@code BlockType.getAssetMap()} writes a fresh
 * catalog to {@code <save>/mods/synthoverseer/block_roles.json}; an
 * {@code overrides.json} sidecar merges operator additions/removals on top. The
 * loader API (this class) stays stable across phases.
 *
 * <p>Loading failures are non-fatal: a missing resource logs a warning and the catalog
 * stays empty; the {@code list_block_roles} tool returns empty buckets without crashing.
 */
public final class BlockRoleCatalog {

    private static final Logger LOG = Logger.getLogger(BlockRoleCatalog.class.getName());
    private static final String RESOURCE_PATH = "/synthoverseer/block_roles.json";

    /** Keys we recognise as role buckets — anything else in the JSON is metadata (version, _note). */
    private static final List<String> KNOWN_ROLES = List.of(
            "wall_blocks",
            "floor_blocks",
            "roof_blocks",
            "door_blocks",
            "window_blocks",
            "fence_blocks",
            "decorative_blocks"
    );

    private final Map<String, List<String>> roles;
    private final int version;

    private BlockRoleCatalog(int version, @Nonnull Map<String, List<String>> roles) {
        this.version = version;
        this.roles = Collections.unmodifiableMap(roles);
    }

    @Nonnull
    public static BlockRoleCatalog load() {
        try (InputStream in = BlockRoleCatalog.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) {
                LOG.warning("[block-roles] resource not found at " + RESOURCE_PATH
                        + " — list_block_roles will return empty buckets");
                return empty();
            }
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Object root = Json.parse(json);
            if (!(root instanceof Map<?, ?> rootObj)) {
                LOG.warning("[block-roles] root is not a JSON object — catalog empty");
                return empty();
            }

            int version = intOf(rootObj.get("version"));
            Map<String, List<String>> built = new LinkedHashMap<>();

            // KNOWN_ROLES first, in declared order, so the LLM sees a stable bucket ordering
            // regardless of how the source file is laid out.
            for (String role : KNOWN_ROLES) {
                List<String> ids = readIds(rootObj.get(role));
                if (!ids.isEmpty()) built.put(role, ids);
            }
            // Then any operator-added bucket the loader didn't pre-name. We skip metadata keys
            // (starting with "_") and obvious schema fields (version) so a stray "_note" entry
            // doesn't end up advertised to the LLM as a structural role.
            for (Map.Entry<?, ?> e : rootObj.entrySet()) {
                String key = e.getKey() instanceof String s ? s : null;
                if (key == null) continue;
                if (key.startsWith("_") || "version".equals(key)) continue;
                if (built.containsKey(key)) continue;
                List<String> ids = readIds(e.getValue());
                if (!ids.isEmpty()) built.put(key, ids);
            }

            int totalIds = built.values().stream().mapToInt(List::size).sum();
            LOG.info("[block-roles] loaded v" + version + " catalog with "
                    + built.size() + " roles, " + totalIds + " block ids");
            return new BlockRoleCatalog(version, built);
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.WARNING, "[block-roles] failed to load " + RESOURCE_PATH, e);
            return empty();
        }
    }

    @Nonnull
    public static BlockRoleCatalog empty() {
        return new BlockRoleCatalog(0, new LinkedHashMap<>());
    }

    /**
     * Build a catalog from a live block-id registry (Story 4.10). Typical caller is
     * {@code SynthOverseerPlugin.setup()} passing
     * {@code BlockType.getAssetMap().getAssetMap().keySet()}. The result merges:
     *
     * <ol>
     *   <li>The {@link BlockRoleHarvester}'s heuristic classification of every id.</li>
     *   <li>{@link BlockRoleOverrides#remove} stripped from each bucket.</li>
     *   <li>{@link BlockRoleOverrides#add} appended (deduped).</li>
     *   <li>Per-bucket cap of {@link BlockRoleHarvester#BUCKET_CAP} re-applied so a
     *       big {@code add} list can't blow the prompt budget.</li>
     * </ol>
     *
     * Empty registry → empty buckets (still a non-empty catalog with the role keys present).
     * Use {@link #load()} as the fallback when the SDK isn't available — they have the same
     * loader API, so {@code list_block_roles} doesn't care which path produced the catalog.
     */
    @Nonnull
    public static BlockRoleCatalog harvest(@Nonnull java.util.Collection<String> blockIds,
                                           @Nonnull BlockRoleOverrides overrides) {
        Map<String, List<String>> harvested = BlockRoleHarvester.harvest(blockIds);

        Map<String, List<String>> merged = new LinkedHashMap<>();
        // 1. Start with KNOWN_ROLES in declared order so iteration is stable regardless of
        //    whether the harvester or the overrides surface them first.
        for (String role : KNOWN_ROLES) {
            merged.put(role, new ArrayList<>(harvested.getOrDefault(role, List.of())));
        }
        // 2. Operator additions can target any role (including custom ones the harvester
        //    doesn't know about). Add those buckets too.
        for (String role : overrides.add().keySet()) {
            merged.putIfAbsent(role, new ArrayList<>());
        }

        // 3. Remove operator-stripped ids.
        for (Map.Entry<String, List<String>> e : overrides.remove().entrySet()) {
            List<String> bucket = merged.get(e.getKey());
            if (bucket != null) bucket.removeAll(e.getValue());
        }

        // 4. Append operator-added ids (deduped, sorted, capped).
        for (Map.Entry<String, List<String>> e : overrides.add().entrySet()) {
            List<String> bucket = merged.get(e.getKey());
            for (String id : e.getValue()) {
                if (id != null && !id.isBlank() && !bucket.contains(id)) bucket.add(id);
            }
        }

        // 5. Cap each bucket so a runaway override can't bloat the LLM prompt.
        Map<String, List<String>> finalMap = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : merged.entrySet()) {
            List<String> ids = e.getValue();
            if (ids.size() > BlockRoleHarvester.BUCKET_CAP) {
                ids = ids.subList(0, BlockRoleHarvester.BUCKET_CAP);
            }
            if (!ids.isEmpty()) finalMap.put(e.getKey(), List.copyOf(ids));
        }

        int total = finalMap.values().stream().mapToInt(List::size).sum();
        LOG.info("[block-roles] harvested catalog: " + finalMap.size() + " roles, "
                + total + " block ids (overrides "
                + (overrides.isEmpty() ? "none" : "applied") + ")");
        return new BlockRoleCatalog(1, finalMap);
    }

    public int version() {
        return version;
    }

    /** Returns all known role buckets, in stable iteration order. Immutable. */
    @Nonnull
    public Map<String, List<String>> roles() {
        return roles;
    }

    /** Returns the bucket for one role, or an empty list if the role is unknown. */
    @Nonnull
    public List<String> get(@Nonnull String role) {
        List<String> ids = roles.get(role);
        return ids == null ? List.of() : ids;
    }

    /** Returns the known role names in stable order. */
    @Nonnull
    public List<String> roleNames() {
        return List.copyOf(roles.keySet());
    }

    @Nonnull
    private static List<String> readIds(Object node) {
        if (!(node instanceof List<?> rawList)) return List.of();
        List<String> out = new ArrayList<>(rawList.size());
        for (Object raw : rawList) {
            if (raw instanceof String s) {
                String trimmed = s.trim();
                if (!trimmed.isEmpty()) out.add(trimmed);
            }
        }
        return List.copyOf(out);
    }

    private static int intOf(Object v) {
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return 0; }
        }
        return 0;
    }
}
