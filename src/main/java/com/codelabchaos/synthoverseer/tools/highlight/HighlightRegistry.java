package com.codelabchaos.synthoverseer.tools.highlight;

import com.hypixel.hytale.protocol.Color;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Per-player active-highlight tracker. Backs {@code highlight_volume} (which auto-rotates
 * colors and evicts oldest on cap), {@code list_highlights}, and {@code clear_highlight}.
 *
 * <h2>Design points</h2>
 *
 * <ul>
 *   <li><b>Cap = {@link #MAX_HIGHLIGHTS_PER_PLAYER}</b> — small on purpose. More than 6 active
 *       markers makes the world look like a Christmas tree and the LLM can't tell them
 *       apart. Adding a 7th evicts the oldest (FIFO) and the eviction is surfaced in the
 *       new highlight's response so the LLM can mention it ("highlighting the tree in
 *       green; replaced your oldest highlight at (12, 64, -87)").</li>
 *   <li><b>Color rotation</b> — a fixed 6-color palette cycled per-player. Distinct primary
 *       + secondary hues so adjacent highlights never share a color until the cycle wraps.
 *       Caller can override with an explicit {@code color} arg.</li>
 *   <li><b>Ids are per-player sequential</b> ({@code 1, 2, 3, …}) — short, LLM-readable.
 *       Eviction frees the slot for reuse but the next assigned id keeps incrementing so
 *       there's no ambiguity between "highlight 3" past and present.</li>
 * </ul>
 *
 * <h2>Thread safety</h2>
 *
 * Coarse {@code synchronized} on the per-player map. All mutations are O(1)-ish (LinkedHashMap
 * iteration to find eviction target is O(n) but n &lt;= 6). Call from any thread.
 */
public final class HighlightRegistry {

    /** Hard cap per player. 6 because that's the palette size and any more is visual chaos. */
    public static final int MAX_HIGHLIGHTS_PER_PLAYER = 6;

    /**
     * Fixed color rotation. Distinct primary/secondary hues so adjacent assignments never
     * collide. Pinned in this order so the LLM can describe color → highlight relationship
     * deterministically ("the red one was your first").
     */
    private static final Color[] PALETTE = new Color[] {
            new Color((byte) 127, (byte) 0,   (byte) 0),    // red
            new Color((byte) 127, (byte) 64,  (byte) 0),    // orange
            new Color((byte) 127, (byte) 127, (byte) 0),    // yellow
            new Color((byte) 0,   (byte) 127, (byte) 0),    // green
            new Color((byte) 0,   (byte) 0,   (byte) 127),  // blue
            new Color((byte) 127, (byte) 0,   (byte) 127),  // magenta
    };

    /** Names in the same order as {@link #PALETTE}. Used in result envelopes + log lines. */
    private static final String[] PALETTE_NAMES = new String[] {
            "red", "orange", "yellow", "green", "blue", "magenta"
    };

    public record Bbox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}

    /**
     * Active highlight entry. The {@code future} cancels the scheduled pulse task; we hold
     * it here so {@code clear_highlight} can stop pulses immediately rather than wait for
     * the natural expiry.
     */
    public static final class Entry {
        public final int id;
        @Nonnull public final Bbox bbox;
        @Nonnull public final Color color;
        @Nonnull public final String colorName;
        public final long createdAtMillis;
        public final long expiresAtMillis;
        @Nullable public final String label;
        @Nonnull public final ScheduledFuture<?> future;

        public Entry(int id, @Nonnull Bbox bbox, @Nonnull Color color, @Nonnull String colorName,
                     long createdAtMillis, long expiresAtMillis,
                     @Nullable String label,
                     @Nonnull ScheduledFuture<?> future) {
            this.id = id;
            this.bbox = bbox;
            this.color = color;
            this.colorName = colorName;
            this.createdAtMillis = createdAtMillis;
            this.expiresAtMillis = expiresAtMillis;
            this.label = label;
            this.future = future;
        }

        public long secondsRemaining() {
            long ms = expiresAtMillis - System.currentTimeMillis();
            return Math.max(0L, ms / 1000L);
        }
    }

    /**
     * Eviction record handed back from {@link #put} when the caller's add bumped one out.
     * The new tool surfaces this to the LLM verbatim so the response can name what was lost.
     */
    public record Eviction(int id, @Nonnull String colorName, @Nonnull Bbox bbox) {}

    /** Per-player insertion-ordered map. LinkedHashMap iteration order = chronological. */
    private final Map<UUID, LinkedHashMap<Integer, Entry>> byPlayer = new java.util.HashMap<>();
    private final AtomicInteger nextId = new AtomicInteger(1);

    /**
     * Register a new highlight. Assigns an id and a color (auto-rotated unless
     * {@code colorOverride} is non-null), evicts the oldest entry if the player is at cap,
     * and returns a {@code Result} carrying the new id, color, and any eviction info.
     */
    @Nonnull
    public synchronized Result put(@Nonnull UUID playerUuid,
                                   @Nonnull Bbox bbox,
                                   long durationMillis,
                                   @Nullable String label,
                                   @Nullable Color colorOverride,
                                   @Nullable String colorOverrideName,
                                   @Nonnull java.util.function.Function<Integer, ScheduledFuture<?>> futureForId) {
        LinkedHashMap<Integer, Entry> stack = byPlayer.computeIfAbsent(playerUuid,
                k -> new LinkedHashMap<>());

        Eviction evicted = null;
        if (stack.size() >= MAX_HIGHLIGHTS_PER_PLAYER) {
            Map.Entry<Integer, Entry> oldest = stack.entrySet().iterator().next();
            stack.remove(oldest.getKey());
            try { oldest.getValue().future.cancel(false); } catch (Throwable ignored) {}
            evicted = new Eviction(oldest.getValue().id, oldest.getValue().colorName, oldest.getValue().bbox);
        }

        int id = nextId.getAndIncrement();
        Color color;
        String colorName;
        if (colorOverride != null) {
            color = colorOverride;
            colorName = colorOverrideName == null ? "custom" : colorOverrideName;
        } else {
            int paletteIdx = paletteIndexForPlayer(stack);
            color = PALETTE[paletteIdx];
            colorName = PALETTE_NAMES[paletteIdx];
        }

        long now = System.currentTimeMillis();
        ScheduledFuture<?> future = futureForId.apply(id);
        Entry entry = new Entry(id, bbox, color, colorName, now, now + durationMillis, label, future);
        stack.put(id, entry);

        return new Result(entry, evicted);
    }

    /**
     * Pick the next color slot for this player. Cycles through {@link #PALETTE} based on
     * the colors currently in use — finds the first index NOT already represented; falls
     * back to incrementing past the highest assigned palette index if all 6 are used (which
     * can't actually happen at cap=6 with eviction, but defensive against future changes).
     */
    private int paletteIndexForPlayer(@Nonnull LinkedHashMap<Integer, Entry> stack) {
        boolean[] used = new boolean[PALETTE.length];
        for (Entry e : stack.values()) {
            for (int i = 0; i < PALETTE.length; i++) {
                if (PALETTE_NAMES[i].equals(e.colorName)) { used[i] = true; break; }
            }
        }
        for (int i = 0; i < PALETTE.length; i++) {
            if (!used[i]) return i;
        }
        // Shouldn't be reachable while cap == palette size, but degrade gracefully.
        return stack.size() % PALETTE.length;
    }

    /** Cancel + remove a specific highlight for the player. */
    public synchronized boolean remove(@Nonnull UUID playerUuid, int id) {
        LinkedHashMap<Integer, Entry> stack = byPlayer.get(playerUuid);
        if (stack == null) return false;
        Entry e = stack.remove(id);
        if (e == null) return false;
        try { e.future.cancel(false); } catch (Throwable ignored) {}
        return true;
    }

    /** Cancel + remove every active highlight for the player. Returns count removed. */
    public synchronized int removeAll(@Nonnull UUID playerUuid) {
        LinkedHashMap<Integer, Entry> stack = byPlayer.remove(playerUuid);
        if (stack == null) return 0;
        int n = 0;
        for (Entry e : stack.values()) {
            try { e.future.cancel(false); } catch (Throwable ignored) {}
            n++;
        }
        return n;
    }

    /** Called by the scheduled task when a highlight expires naturally. No-op if already gone. */
    public synchronized void expire(@Nonnull UUID playerUuid, int id) {
        LinkedHashMap<Integer, Entry> stack = byPlayer.get(playerUuid);
        if (stack != null) stack.remove(id);
    }

    /** Snapshot of all active highlights for the player, in chronological order. */
    @Nonnull
    public synchronized List<Entry> snapshot(@Nonnull UUID playerUuid) {
        LinkedHashMap<Integer, Entry> stack = byPlayer.get(playerUuid);
        if (stack == null || stack.isEmpty()) return List.of();
        return new ArrayList<>(stack.values());
    }

    /** Result of {@link #put} — carries the registered entry plus any FIFO eviction info. */
    public record Result(@Nonnull Entry entry, @Nullable Eviction evicted) {}
}
