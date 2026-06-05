package com.codelabchaos.synthoverseer.tools.place;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Per-player pending prefab preview. Console commands use this to connect
 * {@code /os-prefab-preview} to {@code /os-prefab-place confirm} without asking the player to
 * copy coordinates out of chat.
 */
public final class PrefabPreviewStore {

    public record Preview(
            @Nonnull String previewId,
            @Nonnull String prefabId,
            int originX, int originY, int originZ,
            int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ,
            int highlightId,
            long createdAtMillis) {

        public Preview(@Nonnull String prefabId,
                       int originX, int originY, int originZ,
                       int minX, int minY, int minZ,
                       int maxX, int maxY, int maxZ,
                       int highlightId,
                       long createdAtMillis) {
            this("preview_1", prefabId,
                    originX, originY, originZ,
                    minX, minY, minZ,
                    maxX, maxY, maxZ,
                    highlightId,
                    createdAtMillis);
        }

        @Nonnull
        public Preview movedBy(int dx, int dy, int dz, int newHighlightId) {
            return new Preview(previewId, prefabId,
                    originX + dx, originY + dy, originZ + dz,
                    minX + dx, minY + dy, minZ + dz,
                    maxX + dx, maxY + dy, maxZ + dz,
                    newHighlightId,
                    createdAtMillis);
        }
    }

    private final Map<UUID, LinkedHashMap<String, Preview>> byPlayer = new HashMap<>();

    public synchronized void put(@Nonnull UUID uuid, @Nonnull Preview preview) {
        byPlayer.computeIfAbsent(uuid, ignored -> new LinkedHashMap<>())
                .put(preview.previewId(), preview);
    }

    @Nullable
    public synchronized Preview get(@Nonnull UUID uuid) {
        LinkedHashMap<String, Preview> previews = byPlayer.get(uuid);
        if (previews == null || previews.isEmpty()) return null;
        Preview latest = null;
        for (Preview preview : previews.values()) latest = preview;
        return latest;
    }

    @Nullable
    public synchronized Preview get(@Nonnull UUID uuid, @Nonnull String previewId) {
        LinkedHashMap<String, Preview> previews = byPlayer.get(uuid);
        return previews == null ? null : previews.get(previewId);
    }

    @Nullable
    public synchronized Preview remove(@Nonnull UUID uuid) {
        LinkedHashMap<String, Preview> previews = byPlayer.get(uuid);
        if (previews == null || previews.isEmpty()) return null;
        String latestId = null;
        for (String id : previews.keySet()) latestId = id;
        Preview removed = latestId == null ? null : previews.remove(latestId);
        if (previews.isEmpty()) byPlayer.remove(uuid);
        return removed;
    }

    @Nullable
    public synchronized Preview remove(@Nonnull UUID uuid, @Nonnull String previewId) {
        LinkedHashMap<String, Preview> previews = byPlayer.get(uuid);
        if (previews == null) return null;
        Preview removed = previews.remove(previewId);
        if (previews.isEmpty()) byPlayer.remove(uuid);
        return removed;
    }

    @Nonnull
    public synchronized List<Preview> removeAll(@Nonnull UUID uuid) {
        LinkedHashMap<String, Preview> previews = byPlayer.remove(uuid);
        return previews == null ? List.of() : new ArrayList<>(previews.values());
    }

    @Nonnull
    public synchronized List<Preview> all(@Nonnull UUID uuid) {
        LinkedHashMap<String, Preview> previews = byPlayer.get(uuid);
        return previews == null ? List.of() : new ArrayList<>(previews.values());
    }

    @Nonnull
    public synchronized String nextId(@Nonnull UUID uuid) {
        LinkedHashMap<String, Preview> previews = byPlayer.get(uuid);
        int i = 1;
        while (previews != null && previews.containsKey("preview_" + i)) i++;
        return "preview_" + i;
    }
}
