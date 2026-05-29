package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextSegment;
import com.codelabchaos.synthoverseer.tools.creator.SavedPrefabCatalog;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The catalog-primed-generation context provider (Story 4.9). Injects a compact summary of
 * the top-rated saved prefabs into every prompt so the LLM proposes new buildings that riff
 * on what's already worked.
 *
 * <h2>Why this exists</h2>
 *
 * Without this, every {@code propose_building} call starts from a blank slate: the LLM
 * picks materials from {@code list_block_roles}, sizes from the schema bounds, and rolls
 * fresh aesthetic. After the player has saved a few Tudor sheds rated 5/5, that's wasted
 * work — and worse, the proposals drift in style from one to the next because the LLM has
 * no continuity. This provider gives it continuity for ~60 tokens per turn.
 *
 * <h2>What it injects</h2>
 *
 * Two parts: the top N highest-rated saved entries (rating &gt;= {@link #MIN_RATING}) AND
 * a one-line nudge about the bundled Hytale prefab catalog (Story 4.11 deferral). Sample:
 *
 * <pre>{@code
 * [saved-prefabs] Top-rated buildings you have authored — riff on these when proposing
 * variants in the same style. Call list_saved_prefabs for full details / search; call
 * place_prefab to instantiate one directly.
 *   - tudor_garden_shed | Tudor Garden Shed | 4×3 | rated 5
 *   - late_victorian_townhouse_v1 | Late Victorian | 5×5 | rated 5
 *   - crude_outpost | Crude Outpost | 3×3 | rated 4
 * Bundled Hytale catalog (~7,800 prefabs across Monuments/Incidental, Trees, Cave,
 * Dungeon, Plants, Rock_Formations) is searchable via search_prefabs + place_prefab — use
 * these when something close already exists rather than authoring from scratch.
 * }</pre>
 *
 * Empty saved catalog → still emit the bundled-catalog nudge. The bundled pool is always
 * present regardless of what the player has saved, so the LLM should always be aware of it.
 *
 * <h2>Always-on vs. lookup-on-demand</h2>
 *
 * The vision doc framed this as a "pre-step" before {@code propose_building}. We instead
 * inject it ambiently because:
 *
 * <ul>
 *   <li>One round-trip instead of two — the LLM sees the catalog AND its other context
 *       in the same call.</li>
 *   <li>Works across tool boundaries — {@code revise_spec} and conversational follow-ups
 *       also benefit from the context, not just the initial design call.</li>
 *   <li>The token cost is bounded by {@link #MAX_ENTRIES} so a large catalog doesn't blow
 *       the prompt budget.</li>
 * </ul>
 *
 * Operators who want lookup-on-demand instead can disable this provider via
 * {@code overseer.context.saved-prefabs.enabled=false} — the LLM will then only see the
 * catalog when it explicitly calls {@code list_saved_prefabs}.
 */
public final class SavedPrefabContextProvider implements ContextProvider {

    public static final String NAME = "saved-prefabs";

    /** Filter out junk — low-rated entries would only confuse the LLM. */
    public static final int MIN_RATING = 3;

    /** Hard cap on injected entries to keep prompt token cost bounded. */
    public static final int MAX_ENTRIES = 5;

    private final SavedPrefabCatalog catalog;

    public SavedPrefabContextProvider(@Nonnull SavedPrefabCatalog catalog) {
        this.catalog = catalog;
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
    public ContextSegment gather(@Nullable Ref<EntityStore> playerEntity,
                                 @Nonnull Store<EntityStore> store) {
        // Static / global context — applies whether or not there's a player asking. Catalog
        // memory is server-wide (one catalog per save); per-player scoping is a future story
        // (capabilites.md "Overseer Remembers Per-Player Conversation Context Across Turns").
        //
        // The segment always includes the bundled-catalog nudge (~7,800 prefabs always
        // available via search_prefabs). The saved-entries list is conditional on having
        // at least one entry above MIN_RATING. So we never return null from this provider
        // unless the operator has explicitly disabled it via config.
        List<SavedPrefabCatalog.Entry> top = pickTop();
        return new ContextSegment(NAME, render(top));
    }

    /**
     * Independent of the SDK so unit tests can exercise the ranking + formatting logic
     * without standing up a {@code Store<EntityStore>}.
     */
    @Nonnull
    List<SavedPrefabCatalog.Entry> pickTop() {
        List<SavedPrefabCatalog.Entry> all = catalog.all();
        if (all.isEmpty()) return List.of();
        List<SavedPrefabCatalog.Entry> filtered = new ArrayList<>(all.size());
        for (SavedPrefabCatalog.Entry e : all) {
            if (e.rating() >= MIN_RATING) filtered.add(e);
        }
        // Highest rating first; ties broken by newest saved_at (ISO timestamps sort
        // lexicographically) so the most recent wins.
        filtered.sort(Comparator
                .comparingInt(SavedPrefabCatalog.Entry::rating).reversed()
                .thenComparing(Comparator.comparing(SavedPrefabCatalog.Entry::savedAt).reversed()));
        return filtered.size() > MAX_ENTRIES ? filtered.subList(0, MAX_ENTRIES) : filtered;
    }

    @Nonnull
    String render(@Nonnull List<SavedPrefabCatalog.Entry> entries) {
        StringBuilder b = new StringBuilder(384 + entries.size() * 96);
        if (!entries.isEmpty()) {
            b.append("Top-rated buildings you have authored — riff on these when proposing ")
                    .append("variants in the same style. Call list_saved_prefabs for full ")
                    .append("details / search; call place_prefab to instantiate one directly.\n");
            for (SavedPrefabCatalog.Entry e : entries) {
                b.append("  - ").append(e.id())
                        .append(" | ").append(safeLabel(e))
                        .append(" | ").append(e.footprintLength()).append("×").append(e.footprintWidth())
                        .append(" | rated ").append(e.rating());
                String tagOrFirstVibe = firstTagOrVibe(e);
                if (tagOrFirstVibe != null) {
                    b.append(" | ").append(tagOrFirstVibe);
                }
                b.append('\n');
            }
        }
        // Bundled-catalog nudge — always present so the LLM stays aware of the ~7,800-prefab
        // pool that search_prefabs covers. Stops the model from authoring a Tudor shed from
        // scratch when something close already exists in Monuments/Incidental.
        b.append(BUNDLED_NUDGE);
        // Trim trailing newline so the registry's layout doesn't double-space.
        if (b.length() > 0 && b.charAt(b.length() - 1) == '\n') {
            b.setLength(b.length() - 1);
        }
        return b.toString();
    }

    /**
     * The standing reminder that the bundled Hytale catalog is available. ~50 tokens cost,
     * stops the LLM from authoring from scratch when an existing prefab would do.
     */
    private static final String BUNDLED_NUDGE =
            "Bundled Hytale catalog (~7,800 prefabs across categories like Monuments/Incidental, "
                    + "Trees, Cave, Dungeon, Plants, Rock_Formations, Mineshaft) is searchable "
                    + "via search_prefabs + place_prefab — use these when something close already "
                    + "exists rather than authoring a BuildingSpec from scratch.";

    @Nonnull
    private static String safeLabel(@Nonnull SavedPrefabCatalog.Entry e) {
        String l = e.style().label();
        return l == null || l.isBlank() ? "<no label>" : l;
    }

    @Nullable
    private static String firstTagOrVibe(@Nonnull SavedPrefabCatalog.Entry e) {
        if (!e.tags().isEmpty()) return e.tags().get(0);
        if (!e.style().vibeTags().isEmpty()) return e.style().vibeTags().get(0);
        return null;
    }
}
