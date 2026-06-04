package com.codelabchaos.synthoverseer.tools.tags;

import com.codelabchaos.synthoverseer.llm.Json;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * File-backed world notes keyed by voxel coordinate. This is Overseer-owned metadata, not
 * Hytale block state, so it survives even when the visible marker/hologram surface changes.
 */
public final class VoxelTagStore {

    public static final String FILE_NAME = "voxel_tags.json";

    public record Entry(
            long id,
            @Nonnull String world,
            int x,
            int y,
            int z,
            @Nonnull String text,
            @Nonnull String kind,
            @Nullable UUID playerUuid,
            @Nullable String playerName,
            long createdAtMillis,
            long updatedAtMillis,
            boolean markerRequested,
            boolean markerPlaced,
            @Nullable String markerBlock,
            boolean hologramRequested,
            boolean hologramSpawned,
            @Nullable UUID hologramUuid) {

        @Nonnull
        Entry withSurfaces(boolean markerPlaced,
                           @Nullable String markerBlock,
                           boolean hologramSpawned,
                           @Nullable UUID hologramUuid) {
            return new Entry(id, world, x, y, z, text, kind, playerUuid, playerName,
                    createdAtMillis, System.currentTimeMillis(), markerRequested, markerPlaced,
                    markerBlock, hologramRequested, hologramSpawned, hologramUuid);
        }
    }

    private final Path file;
    private final Map<String, Entry> byKey = new LinkedHashMap<>();
    private final AtomicLong nextId = new AtomicLong(1L);

    public VoxelTagStore(@Nonnull Path directory) {
        this.file = directory.resolve(FILE_NAME);
        load();
    }

    @Nonnull
    public synchronized Entry put(@Nonnull String world,
                                  int x,
                                  int y,
                                  int z,
                                  @Nonnull String text,
                                  @Nonnull String kind,
                                  @Nullable UUID playerUuid,
                                  @Nullable String playerName,
                                  boolean markerRequested,
                                  boolean hologramRequested) {
        String key = key(world, x, y, z);
        Entry existing = byKey.get(key);
        long now = System.currentTimeMillis();
        Entry entry = new Entry(
                existing == null ? nextId.getAndIncrement() : existing.id(),
                world, x, y, z, text, kind,
                playerUuid, playerName,
                existing == null ? now : existing.createdAtMillis(),
                now,
                markerRequested,
                existing != null && existing.markerPlaced(),
                existing == null ? null : existing.markerBlock(),
                hologramRequested,
                existing != null && existing.hologramSpawned(),
                existing == null ? null : existing.hologramUuid());
        byKey.put(key, entry);
        save();
        return entry;
    }

    @Nonnull
    public synchronized Entry updateSurfaces(@Nonnull Entry entry,
                                             boolean markerPlaced,
                                             @Nullable String markerBlock,
                                             boolean hologramSpawned,
                                             @Nullable UUID hologramUuid) {
        Entry current = byKey.get(key(entry.world(), entry.x(), entry.y(), entry.z()));
        if (current == null || current.id() != entry.id()) {
            return entry;
        }
        Entry updated = current.withSurfaces(markerPlaced, markerBlock, hologramSpawned, hologramUuid);
        byKey.put(key(updated.world(), updated.x(), updated.y(), updated.z()), updated);
        save();
        return updated;
    }

    @Nonnull
    public synchronized List<Entry> list(@Nullable String world,
                                         @Nullable String kind,
                                         @Nullable int[] center,
                                         int radius,
                                         int limit) {
        int cappedLimit = Math.max(1, Math.min(200, limit));
        int r2 = Math.max(0, radius) * Math.max(0, radius);
        return byKey.values().stream()
                .filter(e -> world == null || world.isBlank() || e.world().equals(world))
                .filter(e -> kind == null || kind.isBlank() || e.kind().equalsIgnoreCase(kind))
                .filter(e -> center == null || dist2(e, center) <= r2)
                .sorted(Comparator.comparingLong(Entry::updatedAtMillis).reversed())
                .limit(cappedLimit)
                .toList();
    }

    @Nullable
    public synchronized Entry getById(long id) {
        for (Entry entry : byKey.values()) {
            if (entry.id() == id) return entry;
        }
        return null;
    }

    @Nullable
    public synchronized Entry removeById(long id) {
        String found = null;
        Entry entry = null;
        for (Map.Entry<String, Entry> candidate : byKey.entrySet()) {
            if (candidate.getValue().id() == id) {
                found = candidate.getKey();
                entry = candidate.getValue();
                break;
            }
        }
        if (found == null) return null;
        byKey.remove(found);
        save();
        return entry;
    }

    @Nullable
    public synchronized Entry removeAt(@Nonnull String world, int x, int y, int z) {
        Entry removed = byKey.remove(key(world, x, y, z));
        if (removed != null) save();
        return removed;
    }

    private synchronized void load() {
        byKey.clear();
        nextId.set(1L);
        if (!Files.isRegularFile(file)) return;
        try {
            Object root = Json.parse(Files.readString(file, StandardCharsets.UTF_8));
            if (!(root instanceof Map<?, ?> map)) return;
            Object rawEntries = map.get("entries");
            if (!(rawEntries instanceof List<?> entries)) return;
            long maxId = 0L;
            for (Object raw : entries) {
                Entry entry = parseEntry(raw);
                if (entry == null) continue;
                byKey.put(key(entry.world(), entry.x(), entry.y(), entry.z()), entry);
                if (entry.id() > maxId) maxId = entry.id();
            }
            nextId.set(maxId + 1L);
        } catch (Throwable ignored) {
            byKey.clear();
            nextId.set(1L);
        }
    }

    private synchronized void save() {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, toJson(), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicMoveFailed) {
            try {
                Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                Files.writeString(tmp, toJson(), StandardCharsets.UTF_8);
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new IllegalStateException("failed to save voxel tags: " + e.getMessage(), e);
            }
        }
    }

    @Nonnull
    private String toJson() {
        StringBuilder b = new StringBuilder(512 + byKey.size() * 256);
        b.append("{\n  \"version\": 1,\n  \"entries\": [");
        boolean first = true;
        for (Entry e : byKey.values()) {
            if (!first) b.append(',');
            first = false;
            b.append("\n    {");
            append(b, "id", e.id()).append(',');
            append(b, "world", e.world()).append(',');
            append(b, "x", e.x()).append(',');
            append(b, "y", e.y()).append(',');
            append(b, "z", e.z()).append(',');
            append(b, "text", e.text()).append(',');
            append(b, "kind", e.kind()).append(',');
            appendNullable(b, "player_uuid", e.playerUuid() == null ? null : e.playerUuid().toString()).append(',');
            appendNullable(b, "player_name", e.playerName()).append(',');
            append(b, "created_at", e.createdAtMillis()).append(',');
            append(b, "updated_at", e.updatedAtMillis()).append(',');
            append(b, "marker_requested", e.markerRequested()).append(',');
            append(b, "marker_placed", e.markerPlaced()).append(',');
            appendNullable(b, "marker_block", e.markerBlock()).append(',');
            append(b, "hologram_requested", e.hologramRequested()).append(',');
            append(b, "hologram_spawned", e.hologramSpawned()).append(',');
            appendNullable(b, "hologram_uuid", e.hologramUuid() == null ? null : e.hologramUuid().toString());
            b.append('}');
        }
        b.append("\n  ]\n}\n");
        return b.toString();
    }

    @Nullable
    private static Entry parseEntry(@Nullable Object raw) {
        if (!(raw instanceof Map<?, ?> m)) return null;
        String world = string(m.get("world"), null);
        String text = string(m.get("text"), null);
        if (world == null || text == null) return null;
        long id = longValue(m.get("id"), 0L);
        int x = (int) longValue(m.get("x"), 0L);
        int y = (int) longValue(m.get("y"), 0L);
        int z = (int) longValue(m.get("z"), 0L);
        String kind = string(m.get("kind"), "note");
        UUID playerUuid = uuid(string(m.get("player_uuid"), null));
        String playerName = string(m.get("player_name"), null);
        long createdAt = longValue(m.get("created_at"), System.currentTimeMillis());
        long updatedAt = longValue(m.get("updated_at"), createdAt);
        boolean markerRequested = bool(m.get("marker_requested"), false);
        boolean markerPlaced = bool(m.get("marker_placed"), false);
        String markerBlock = string(m.get("marker_block"), null);
        boolean hologramRequested = bool(m.get("hologram_requested"), false);
        boolean hologramSpawned = bool(m.get("hologram_spawned"), false);
        UUID hologramUuid = uuid(string(m.get("hologram_uuid"), null));
        if (id <= 0L) return null;
        return new Entry(id, world, x, y, z, text, kind, playerUuid, playerName, createdAt,
                updatedAt, markerRequested, markerPlaced, markerBlock, hologramRequested,
                hologramSpawned, hologramUuid);
    }

    private static int dist2(@Nonnull Entry e, @Nonnull int[] center) {
        int dx = e.x() - center[0];
        int dy = e.y() - center[1];
        int dz = e.z() - center[2];
        return dx * dx + dy * dy + dz * dz;
    }

    @Nonnull
    private static String key(@Nonnull String world, int x, int y, int z) {
        return world + ":" + x + "," + y + "," + z;
    }

    @Nullable
    private static UUID uuid(@Nullable String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static long longValue(@Nullable Object value, long fallback) {
        if (value instanceof Number n) return n.longValue();
        if (value instanceof String s) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static boolean bool(@Nullable Object value, boolean fallback) {
        if (value instanceof Boolean b) return b;
        if (value instanceof String s) return Boolean.parseBoolean(s);
        return fallback;
    }

    @Nullable
    private static String string(@Nullable Object value, @Nullable String fallback) {
        return value instanceof String s ? s : fallback;
    }

    @Nonnull
    private static StringBuilder append(@Nonnull StringBuilder b, @Nonnull String key, long value) {
        return b.append('"').append(key).append("\":").append(value);
    }

    @Nonnull
    private static StringBuilder append(@Nonnull StringBuilder b, @Nonnull String key, boolean value) {
        return b.append('"').append(key).append("\":").append(value);
    }

    @Nonnull
    private static StringBuilder append(@Nonnull StringBuilder b, @Nonnull String key, @Nonnull String value) {
        Objects.requireNonNull(value, "value");
        return b.append('"').append(key).append("\":\"").append(Json.escape(value)).append('"');
    }

    @Nonnull
    private static StringBuilder appendNullable(@Nonnull StringBuilder b,
                                                @Nonnull String key,
                                                @Nullable String value) {
        b.append('"').append(key).append("\":");
        if (value == null) b.append("null");
        else b.append('"').append(Json.escape(value)).append('"');
        return b;
    }
}
