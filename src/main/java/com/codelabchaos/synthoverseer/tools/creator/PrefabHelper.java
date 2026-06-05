package com.codelabchaos.synthoverseer.tools.creator;

import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.prefab.PrefabStore;
import com.hypixel.hytale.server.core.prefab.selection.standard.BlockSelection;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Bridge between our typed {@link BlockPlacement} list (the SpecCompiler output) and
 * Hytale's native {@link BlockSelection} / {@link PrefabStore} APIs (Story 4.4).
 *
 * <h2>Why this exists</h2>
 *
 * Two Creator-tier downstream tools need a stable shape on this side of the SDK:
 *
 * <ul>
 *   <li>{@code materialize_building} (Story 4.6) compiles a {@link BuildingSpec} to a
 *       {@code List<BlockPlacement>} via {@link SpecCompiler#compile}, then needs that list
 *       as a {@link BlockSelection} to call {@code BlockSelection.place(...)}. Going through
 *       a selection (instead of looping {@code chunk.setBlock}) gets us Hytale's native
 *       {@code /undo} stack for free.</li>
 *   <li>{@code save_prefab} (Story 4.8) takes the same selection and writes it via
 *       {@link PrefabStore#saveServerPrefab(String, BlockSelection, boolean)} so the
 *       Overseer's own outputs are editor-compatible — {@code /prefab list},
 *       {@code /prefab paste}, and {@code /editprefab} all work on what we save.</li>
 * </ul>
 *
 * Putting both wrappers behind one class keeps the SDK touchpoint small and lets us swap
 * out the storage layer (per-save directory, sidecar metadata, etc.) without rewriting the
 * tools.
 *
 * <h2>Block id resolution</h2>
 *
 * Each {@link BlockPlacement#blockId()} is a string ({@code "Wood_Softwood_Planks"}); the
 * SDK's {@link BlockSelection#addBlockAtWorldPos} wants an int. We resolve via
 * {@code BlockType.getBlockIdOrUnknown(...)} — same path {@code place_blocks} uses. Misses
 * land in {@link Result#unknownIds()} as a deduplicated list so the caller can surface a
 * structured error to the LLM and the model can try a different block from the role catalog.
 *
 * <h2>Thread safety</h2>
 *
 * Stateless. All SDK calls must run on the world thread (same constraint as
 * {@code BlockSelection.place} and {@code chunk.setBlock}). The caller is responsible for
 * hopping; this helper assumes it is already on the right thread.
 *
 * <h2>What we deliberately don't do</h2>
 *
 * <ul>
 *   <li>No catalog sidecar — that's Story 4.8.</li>
 *   <li>No rotation in v1 — the SpecCompiler renders at a fixed orientation;
 *       {@code BlockSelection.rotate} comes in if/when we add a {@code rotation} arg to
 *       {@code materialize_building}.</li>
 *   <li>No region capture (world → selection) — that's Story 4.8's
 *       {@code save_region_as_prefab} flow.</li>
 *   <li>No retry on disk failure — log + surface; the LLM/operator decides.</li>
 * </ul>
 */
public final class PrefabHelper {

    private static final Logger LOG = Logger.getLogger(PrefabHelper.class.getName());

    private PrefabHelper() {}

    /**
     * Result of building a {@link BlockSelection} from a {@link BlockPlacement} list. The
     * selection is populated as far as resolution allowed — placements whose
     * {@link BlockPlacement#blockId()} could not be resolved are skipped and named in
     * {@link #unknownIds}.
     */
    public record BuildResult(
            @Nonnull BlockSelection selection,
            int placedCount,
            int skippedCount,
            @Nonnull List<String> unknownIds) {}

    /** Result of {@link #save}. {@code ok=false} entries carry a human-readable error. */
    public record SaveResult(
            boolean ok,
            @Nonnull String name,
            int blockCount,
            @Nonnull List<String> unknownIds,
            @Nullable String error) {}

    /**
     * Build a fresh {@link BlockSelection} from the compiled placements. The blocks are
     * added at their compiled world coordinates; the selection's anchor is set to
     * {@code (anchorX, anchorY, anchorZ)} so a later {@code place(...)} translates the
     * blocks so the anchor lands at the new position.
     *
     * <p>v1: rotation, filler, support-value all 0 — defaults that match how
     * {@code place_blocks} writes a single block.
     *
     * @param placements compiled placements (typically {@code SpecCompiler.compile(...)} output)
     * @param anchorX    world-X to use as the selection anchor (typically the build origin)
     * @param anchorY    world-Y anchor
     * @param anchorZ    world-Z anchor
     * @return a populated selection plus stats. Never null; an empty placement list yields
     *         a selection with {@code placedCount=0}.
     */
    @Nonnull
    public static BuildResult toBlockSelection(@Nonnull List<BlockPlacement> placements,
                                               int anchorX, int anchorY, int anchorZ) {
        BlockSelection selection = new BlockSelection(placements.size(), 0);
        selection.setAnchorAtWorldPos(anchorX, anchorY, anchorZ);

        List<String> unknown = new ArrayList<>();
        int placed = 0;
        int skipped = 0;

        for (BlockPlacement p : placements) {
            int blockId;
            try {
                blockId = BlockType.getBlockIdOrUnknown(
                        p.blockId(), "PrefabHelper.toBlockSelection", new Object[0]);
            } catch (Throwable t) {
                if (!unknown.contains(p.blockId())) unknown.add(p.blockId());
                skipped++;
                continue;
            }
            if (blockId == BlockType.UNKNOWN_ID) {
                if (!unknown.contains(p.blockId())) unknown.add(p.blockId());
                skipped++;
                continue;
            }
            try {
                selection.addBlockAtWorldPos(p.x(), p.y(), p.z(), blockId, p.rotation(), 0, 0);
                placed++;
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[prefab-helper] addBlockAtWorldPos failed at ("
                        + p.x() + "," + p.y() + "," + p.z() + ") block=" + p.blockId(), t);
                skipped++;
            }
        }

        return new BuildResult(selection, placed, skipped, unknown);
    }

    /**
     * Save a compiled placement list as a server prefab. Equivalent to:
     * <pre>{@code
     * BlockSelection s = PrefabHelper.toBlockSelection(placements, anchorX, anchorY, anchorZ).selection();
     * PrefabStore.get().saveServerPrefab(name, s, overwrite);
     * }</pre>
     * with the resolution-error reporting and the SDK-call try/catch bundled in.
     *
     * <p>The {@code name} is normalised through {@link #normaliseName(String)} before
     * dispatch: leading/trailing slashes stripped, {@code .prefab.json} suffix stripped.
     * The on-disk file ends up under {@code <save>/Prefabs/<name>.prefab.json}.
     *
     * <p>Returns a {@link SaveResult} — the caller is expected to surface the {@code error}
     * to the LLM or operator. Partial success (some blocks resolved, some didn't) still
     * proceeds with the resolvable subset and reports the misses in {@code unknownIds}; the
     * caller can decide whether to treat that as a hard failure.
     */
    @Nonnull
    public static SaveResult save(@Nonnull String name,
                                  @Nonnull List<BlockPlacement> placements,
                                  int anchorX, int anchorY, int anchorZ,
                                  boolean overwrite) {
        String normalised = normaliseName(name);
        if (normalised.isEmpty()) {
            return new SaveResult(false, name, 0, List.of(), "name is blank after normalisation");
        }
        BuildResult build = toBlockSelection(placements, anchorX, anchorY, anchorZ);

        if (build.placedCount == 0) {
            return new SaveResult(false, normalised, 0, build.unknownIds,
                    "no blocks resolved — refusing to save an empty prefab");
        }

        try {
            PrefabStore.get().saveServerPrefab(normalised, build.selection, overwrite);
            LOG.info("[prefab-helper] saved server prefab name=" + normalised
                    + " blocks=" + build.placedCount
                    + (build.skippedCount > 0 ? " skipped=" + build.skippedCount : ""));
            return new SaveResult(true, normalised, build.placedCount, build.unknownIds, null);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[prefab-helper] saveServerPrefab failed name=" + normalised, t);
            return new SaveResult(false, normalised, build.placedCount, build.unknownIds,
                    "PrefabStore.saveServerPrefab threw: " + String.valueOf(t.getMessage()));
        }
    }

    /**
     * Load a server-saved prefab as a {@link BlockSelection} so the caller can
     * {@code place(...)} or further transform it. Returns {@code null} if the prefab is
     * missing or the SDK throws — caller decides how to surface to the LLM (typically
     * {@code {"error": "prefab '<name>' not found"}}).
     *
     * <p>This is a thin wrapper today; the value of having it here is that {@code
     * save_prefab}'s storage layout (server-saved under our namespace) and the matching
     * lookup live in one file.
     */
    @Nullable
    public static BlockSelection load(@Nonnull String name) {
        String normalised = normaliseName(name);
        if (normalised.isEmpty()) return null;
        try {
            return PrefabStore.get().getServerPrefab(normalised);
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[prefab-helper] getServerPrefab miss/threw for name=" + normalised, t);
            return null;
        }
    }

    /**
     * Strip leading/trailing slashes and an optional {@code .prefab.json} suffix from a
     * caller-provided name. The on-disk file ends up at
     * {@code <save>/Prefabs/<normalised>.prefab.json} regardless.
     */
    @Nonnull
    public static String normaliseName(@Nonnull String raw) {
        String s = raw.trim();
        while (s.startsWith("/")) s = s.substring(1);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".prefab.json")) {
            s = s.substring(0, s.length() - ".prefab.json".length());
        }
        return s.trim();
    }
}
