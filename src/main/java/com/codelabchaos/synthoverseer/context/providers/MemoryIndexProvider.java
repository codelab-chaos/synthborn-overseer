package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextSegment;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryEntry;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryScope;
import com.codelabchaos.synthoverseer.tools.memory.MemoryStore;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;

/**
 * Always-on context provider that injects the Overseer's memory INDEX (slugs + descriptions +
 * types) into every prompt — bodies are NOT included; the LLM calls {@code recall(slug)} when
 * a description looks relevant. Cheap segment (~50-300 bytes for typical N≤30 memories) that
 * lets the LLM know what it remembers without burning a tool call every turn.
 *
 * <p>Provider id: {@code memory-index}. Default-enabled. Disable with
 * {@code overseer.context.memory-index.enabled=false}.
 *
 * <h2>What the LLM sees</h2>
 *
 * <pre>
 * [memory-index]
 * Memories you can recall (call recall(slug) for full content):
 *   player scope:
 *     prefers-tudor-builds (preference) — Player prefers Tudor / English country aesthetic
 *     main-base-coords (location) — Main base at (-240, 141, -7)
 *   world scope:
 *     village-needs-flat-ground (feedback) — Plan markers before placing village structures
 * </pre>
 *
 * If the player has no memories AND there are no world memories, this provider returns null
 * so we don't burn tokens on an empty segment.
 */
public final class MemoryIndexProvider implements ContextProvider {

    public static final String NAME = "memory-index";

    private final MemoryStore store;

    public MemoryIndexProvider(@Nonnull MemoryStore store) {
        this.store = store;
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
        UUID playerUuid = null;
        if (playerEntity != null) {
            PlayerRef ref = store.getComponent(playerEntity, PlayerRef.getComponentType());
            if (ref != null) playerUuid = ref.getUuid();
        }

        List<MemoryEntry> playerEntries = playerUuid == null
                ? List.of()
                : this.store.list(playerUuid, MemoryScope.PLAYER, null, null);
        List<MemoryEntry> worldEntries = this.store.list(null, MemoryScope.WORLD, null, null);

        if (playerEntries.isEmpty() && worldEntries.isEmpty()) {
            return null;
        }

        StringBuilder b = new StringBuilder(256);
        b.append("[memory-index]\n");
        b.append("Memories you can recall (call recall(slug) for full content):\n");
        if (!playerEntries.isEmpty()) {
            b.append("  player scope:\n");
            for (MemoryEntry e : playerEntries) {
                b.append("    ").append(e.slug())
                        .append(" (").append(e.type().token()).append(") — ")
                        .append(e.description()).append('\n');
            }
        }
        if (!worldEntries.isEmpty()) {
            b.append("  world scope:\n");
            for (MemoryEntry e : worldEntries) {
                b.append("    ").append(e.slug())
                        .append(" (").append(e.type().token()).append(") — ")
                        .append(e.description()).append('\n');
            }
        }
        return new ContextSegment(NAME, b.toString());
    }
}
