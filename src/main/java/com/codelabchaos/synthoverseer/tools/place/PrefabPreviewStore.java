package com.codelabchaos.synthoverseer.tools.place;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Per-player pending prefab preview. Console commands use this to connect
 * {@code /os-prefab-preview} to {@code /os-prefab-place confirm} without asking the player to
 * copy coordinates out of chat.
 */
public final class PrefabPreviewStore {

    public record Preview(
            @Nonnull String prefabId,
            int originX, int originY, int originZ,
            int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ,
            int highlightId,
            long createdAtMillis) {

        @Nonnull
        public Preview movedBy(int dx, int dy, int dz, int newHighlightId) {
            return new Preview(prefabId,
                    originX + dx, originY + dy, originZ + dz,
                    minX + dx, minY + dy, minZ + dz,
                    maxX + dx, maxY + dy, maxZ + dz,
                    newHighlightId,
                    createdAtMillis);
        }
    }

    private final Map<UUID, Preview> byPlayer = new HashMap<>();

    public synchronized void put(@Nonnull UUID uuid, @Nonnull Preview preview) {
        byPlayer.put(uuid, preview);
    }

    @Nullable
    public synchronized Preview get(@Nonnull UUID uuid) {
        return byPlayer.get(uuid);
    }

    @Nullable
    public synchronized Preview remove(@Nonnull UUID uuid) {
        return byPlayer.remove(uuid);
    }
}
