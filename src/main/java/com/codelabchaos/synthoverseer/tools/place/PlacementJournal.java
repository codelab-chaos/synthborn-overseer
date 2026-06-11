package com.codelabchaos.synthoverseer.tools.place;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-player rolling journal of <em>every</em> world mutation the Overseer makes on a player's
 * behalf — prefab placements ({@link PlacePrefabTool}), raw block shapes (place_blocks),
 * materialized buildings/villages, routed paths, and builder commands. Lets
 * {@code list_placements} answer "what did you put down?" without grepping logs, lets
 * {@code undo_last_placement} pop entries in sync with Hytale's native {@code /undo}, lets
 * {@code remove_placement} restore an arbitrary entry from its block snapshot, and feeds the
 * always-on recent-placements context segment so the Overseer never denies its own builds.
 *
 * <p>Each entry carries a {@link Entry#kind() kind} discriminator (e.g. {@code "prefab"},
 * {@code "blocks"}, {@code "building"}, {@code "village"}, {@code "path"}, {@code "builder"})
 * and a human/LLM-facing {@link Entry#label() label}. Entries with a captured block snapshot
 * are selectively restorable; entries without one (oversized regions, or opaque builder
 * commands whose before-state we can't cheaply snapshot) still list and still LIFO-undo.
 *
 * <h2>Snapshot storage</h2>
 *
 * Each entry optionally carries an {@code int[]} snapshot of the original block ids inside
 * the prefab's bounding box, captured on the world thread {@code BEFORE} the place call. The
 * snapshot is row-major in {@code (x, y, z)} order: index = {@code ((dx * dimY) + dy) * dimZ + dz}.
 * That lets {@code remove_placement} write the snapshot back at any depth — Hytale's native
 * {@code /undo} is LIFO-only and cannot target an arbitrary entry.
 *
 * <p>Entries above {@link #MAX_SNAPSHOT_VOLUME} skip the snapshot (snapshot left null). Those
 * placements can still appear in {@code list_placements} and still be undone via the LIFO
 * {@code /undo} path; they just can't be selectively removed via {@code remove_placement}.
 *
 * <h2>Lifetime</h2>
 *
 * In-memory only — cleared on plugin shutdown. Persistence (saving across restarts) is a
 * follow-up if we ever care; for the M4 Phase 1 loop, in-memory matches Hytale's own
 * BuilderTools stack which also clears on restart.
 *
 * <p>Bounded to {@link #MAX_ENTRIES_PER_PLAYER} per player.
 *
 * <p>Thread-safe via coarse {@code synchronized} on the map. Volumes are low (one append per
 * place_prefab call, one read per list / undo) so a single mutex is fine.
 */
public final class PlacementJournal {

    /** Cap per player. Village marker plans can create 20+ small restorable entries. */
    public static final int MAX_ENTRIES_PER_PLAYER = 80;

    /**
     * Skip the snapshot for prefabs larger than this voxel count. Snapshotting a giant
     * monument is wasted memory — the LLM is unlikely to want to remove a 50k-block dungeon
     * surgically, and {@code /undo} still works as the LIFO fallback.
     */
    public static final int MAX_SNAPSHOT_VOLUME = 30_000;

    public record Entry(
            long id,
            @Nonnull String kind,
            @Nonnull String label,
            int originX, int originY, int originZ,
            int sizeX, int sizeY, int sizeZ,
            int snapMinX, int snapMinY, int snapMinZ,
            int snapDimX, int snapDimY, int snapDimZ,
            @Nullable int[] snapshotBlocks,
            long placedAtMillis) {

        /** {@code true} when {@code remove_placement} can selectively restore this entry. */
        public boolean isRestorable() {
            return snapshotBlocks != null;
        }

        /** Total voxels in the snapshot region (may be 0 if no snapshot was captured). */
        public int snapshotVolume() {
            return snapshotBlocks == null ? 0 : snapDimX * snapDimY * snapDimZ;
        }
    }

    private final Map<UUID, Deque<Entry>> byPlayer = new HashMap<>();
    private final AtomicLong nextId = new AtomicLong(1L);

    /**
     * Append a successful placement with a captured block snapshot. Pass {@code null} for
     * {@code snapshotBlocks} to record the placement without a snapshot (entry stays
     * non-restorable but still appears in {@code list_placements}).
     */
    public synchronized long append(@Nonnull UUID playerUuid,
                                    @Nonnull String kind,
                                    @Nonnull String label,
                                    int originX, int originY, int originZ,
                                    @Nullable int[] size,
                                    int snapMinX, int snapMinY, int snapMinZ,
                                    int snapDimX, int snapDimY, int snapDimZ,
                                    @Nullable int[] snapshotBlocks) {
        Deque<Entry> stack = byPlayer.computeIfAbsent(playerUuid, k -> new ArrayDeque<>());
        long id = nextId.getAndIncrement();
        int sx = size != null && size.length == 3 ? size[0] : 0;
        int sy = size != null && size.length == 3 ? size[1] : 0;
        int sz = size != null && size.length == 3 ? size[2] : 0;
        stack.push(new Entry(id, kind, label, originX, originY, originZ, sx, sy, sz,
                snapMinX, snapMinY, snapMinZ, snapDimX, snapDimY, snapDimZ,
                snapshotBlocks, System.currentTimeMillis()));
        while (stack.size() > MAX_ENTRIES_PER_PLAYER) stack.removeLast();
        return id;
    }

    /** Newest-first snapshot for the given player; empty list if none. */
    @Nonnull
    public synchronized List<Entry> recent(@Nonnull UUID playerUuid, int limit) {
        Deque<Entry> stack = byPlayer.get(playerUuid);
        if (stack == null || stack.isEmpty()) return List.of();
        List<Entry> out = new ArrayList<>(Math.min(stack.size(), Math.max(1, limit)));
        int taken = 0;
        for (Entry e : stack) {
            if (taken >= limit) break;
            out.add(e);
            taken++;
        }
        return out;
    }

    /** Find a specific entry for the given player by journal id. Null if not found. */
    @Nullable
    public synchronized Entry get(@Nonnull UUID playerUuid, long entryId) {
        Deque<Entry> stack = byPlayer.get(playerUuid);
        if (stack == null) return null;
        for (Entry e : stack) {
            if (e.id() == entryId) return e;
        }
        return null;
    }

    /** Remove + return the newest entry for the player. Null if empty. */
    @Nullable
    public synchronized Entry popLast(@Nonnull UUID playerUuid) {
        Deque<Entry> stack = byPlayer.get(playerUuid);
        if (stack == null || stack.isEmpty()) return null;
        return stack.pop();
    }

    /** Look at the newest entry without removing it. Null if empty. */
    @Nullable
    public synchronized Entry peekLast(@Nonnull UUID playerUuid) {
        Deque<Entry> stack = byPlayer.get(playerUuid);
        if (stack == null || stack.isEmpty()) return null;
        return stack.peek();
    }

    /** Remove a specific entry by journal id. Returns true if it was removed. */
    public synchronized boolean removeById(@Nonnull UUID playerUuid, long entryId) {
        Deque<Entry> stack = byPlayer.get(playerUuid);
        if (stack == null) return false;
        return stack.removeIf(e -> e.id() == entryId);
    }

    public synchronized int size(@Nonnull UUID playerUuid) {
        Deque<Entry> stack = byPlayer.get(playerUuid);
        return stack == null ? 0 : stack.size();
    }
}
