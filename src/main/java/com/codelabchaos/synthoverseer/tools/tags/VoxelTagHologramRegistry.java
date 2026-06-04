package com.codelabchaos.synthoverseer.tools.tags;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;

/** Runtime-only refs for hologram entities spawned this server session. */
public final class VoxelTagHologramRegistry {

    private final Map<Long, Ref<EntityStore>> byTagId = new HashMap<>();

    public synchronized void put(long tagId, @Nonnull Ref<EntityStore> ref) {
        byTagId.put(tagId, ref);
    }

    @Nullable
    public synchronized Ref<EntityStore> remove(long tagId) {
        return byTagId.remove(tagId);
    }
}
