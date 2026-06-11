package com.codelabchaos.synthoverseer.tools.mob;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * In-memory registry for mobs spawned through Overseer tools. We intentionally only track
 * entities we created; despawn/move tools should not target arbitrary world entities.
 */
public final class MobSpawnRegistry {

    public record Entry(long id,
                        @Nonnull UUID owner,
                        @Nonnull String role,
                        @Nullable String model,
                        @Nonnull Ref<EntityStore> ref,
                        @Nonnull Vector3d spawnPosition,
                        @Nonnull Instant createdAt) {
    }

    private long nextId = 1L;
    private final Map<Long, Entry> byId = new LinkedHashMap<>();

    @Nonnull
    public synchronized Entry add(@Nonnull UUID owner,
                                  @Nonnull String role,
                                  @Nullable String model,
                                  @Nonnull Ref<EntityStore> ref,
                                  @Nonnull Vector3d spawnPosition) {
        Entry e = new Entry(nextId++, owner, role, model, ref, new Vector3d(spawnPosition), Instant.now());
        byId.put(e.id(), e);
        return e;
    }

    @Nullable
    public synchronized Entry get(long id) {
        return byId.get(id);
    }

    @Nullable
    public synchronized Entry remove(long id) {
        return byId.remove(id);
    }

    @Nonnull
    public synchronized List<Entry> list(@Nullable UUID owner) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : byId.values()) {
            if (owner == null || owner.equals(e.owner())) out.add(e);
        }
        out.sort(Comparator.comparingLong(Entry::id));
        return out;
    }

    public synchronized void removeInvalid() {
        byId.entrySet().removeIf(e -> !e.getValue().ref().isValid());
    }
}
