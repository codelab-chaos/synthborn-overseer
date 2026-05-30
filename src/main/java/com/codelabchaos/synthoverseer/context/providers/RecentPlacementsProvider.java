package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextSegment;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;

/**
 * Always-on context provider that lists what the Overseer has recently placed for the calling
 * player, drawn from the {@link PlacementJournal}. Without this, the model has no memory of its
 * own builds between turns and will flatly deny placing something it placed moments earlier
 * (the "you did place a column" failure). With it, the journal is grounding the model sees every
 * turn — so it can confirm, locate, and undo its work instead of hallucinating an empty history.
 *
 * <p>Provider id: {@code recent-placements}. Default-enabled. Disable with
 * {@code overseer.context.recent-placements.enabled=false}. Returns {@code null} (no segment,
 * no tokens) when the player has placed nothing this session.
 *
 * <h2>What the LLM sees</h2>
 *
 * <pre>
 * [recent-placements]
 * You placed these for this player (newest first). undo_last_placement pops the newest;
 * remove_placement &lt;id&gt; removes a specific restorable one; /undo is LIFO.
 *   #12 blocks "Rock_Marble column ×20" @ (-198,139,-13)  2m ago [restorable]
 *   #11 prefab "tudor_house" @ (-240,141,-7)  14m ago [restorable]
 *   #7 building "My Shed" @ (-230,140,0)  31m ago [lifo-only]
 * </pre>
 */
public final class RecentPlacementsProvider implements ContextProvider {

    public static final String NAME = "recent-placements";

    /** How many recent entries to surface. The journal itself caps at 20 per player. */
    private static final int LIMIT = 8;

    private final PlacementJournal journal;

    public RecentPlacementsProvider(@Nonnull PlacementJournal journal) {
        this.journal = journal;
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
        if (playerEntity == null) return null;
        PlayerRef ref = store.getComponent(playerEntity, PlayerRef.getComponentType());
        UUID playerUuid = (ref != null) ? ref.getUuid() : null;
        if (playerUuid == null) return null;

        List<PlacementJournal.Entry> recent = journal.recent(playerUuid, LIMIT);
        if (recent.isEmpty()) return null;

        int total = journal.size(playerUuid);
        long now = System.currentTimeMillis();

        StringBuilder b = new StringBuilder(256);
        b.append("[recent-placements]\n");
        b.append("You placed these for this player (newest first). undo_last_placement pops the "
                + "newest; remove_placement <id> removes a specific restorable one; /undo is LIFO.\n");
        for (PlacementJournal.Entry e : recent) {
            b.append("  #").append(e.id())
                    .append(' ').append(e.kind())
                    .append(" \"").append(e.label()).append('"')
                    .append(" @ (").append(e.originX()).append(',').append(e.originY())
                    .append(',').append(e.originZ()).append(')')
                    .append("  ").append(humanAge(now - e.placedAtMillis())).append(" ago")
                    .append(e.isRestorable() ? " [restorable]" : " [lifo-only]")
                    .append('\n');
        }
        if (total > recent.size()) {
            b.append("  (+").append(total - recent.size())
                    .append(" older — call list_placements for the full stack)\n");
        }
        return new ContextSegment(NAME, b.toString());
    }

    /** Coarse age label: seconds, minutes, or hours. Good enough for "did I just do that?". */
    @Nonnull
    private static String humanAge(long ms) {
        long s = Math.max(0, ms) / 1000;
        if (s < 60) return s + "s";
        long m = s / 60;
        if (m < 60) return m + "m";
        return (m / 60) + "h";
    }
}
