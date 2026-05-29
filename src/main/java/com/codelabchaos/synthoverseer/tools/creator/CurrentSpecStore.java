package com.codelabchaos.synthoverseer.tools.creator;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Per-player conversation memory for the M4 design loop: the most recent
 * {@link BuildingSpec} the LLM proposed for a given player, kept in memory until they
 * either materialise it, save it, cancel it, or it ages out.
 *
 * <h2>Lifetime</h2>
 *
 * Entries auto-expire {@link #TTL_MS} after the last touch ({@code put} or {@code get}).
 * Default is 30 minutes — long enough for a back-and-forth design conversation, short
 * enough that a forgotten spec from yesterday doesn't surprise the player when they ask
 * for "another like the last one." Cancellation via {@link #clear} is explicit.
 *
 * <p>In-memory only, cleared on plugin shutdown. The catalog ({@code prefab_catalog.json})
 * is the durable side; the current_spec store is conversational state.
 *
 * <h2>Threading</h2>
 *
 * Coarse {@code synchronized} on the map. Volumes are low (one put per propose, one get
 * per revise / materialize / save), so a single mutex is fine. The
 * {@link com.codelabchaos.synthoverseer.tools.place.PlacementJournal} uses the same
 * pattern for the same reasons.
 */
public final class CurrentSpecStore {

    public static final long TTL_MS = TimeUnit.MINUTES.toMillis(30);

    private final Map<UUID, Entry> byPlayer = new HashMap<>();
    private final Clock clock;

    public CurrentSpecStore() {
        this(Clock.systemUTC());
    }

    /** Test-only: inject a clock so TTL behaviour is deterministic. */
    public CurrentSpecStore(@Nonnull Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Insert or replace the active spec for a player. Resets the TTL. */
    public synchronized void put(@Nonnull UUID player, @Nonnull BuildingSpec spec) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(spec, "spec");
        byPlayer.put(player, new Entry(spec, clock.millis()));
    }

    /** Return the active spec for a player or {@code null} if absent / expired. */
    @Nullable
    public synchronized BuildingSpec get(@Nonnull UUID player) {
        Entry e = byPlayer.get(player);
        if (e == null) return null;
        if (isExpired(e)) {
            byPlayer.remove(player);
            return null;
        }
        // Touch on read so an active conversation keeps the spec alive.
        byPlayer.put(player, new Entry(e.spec, clock.millis()));
        return e.spec;
    }

    /**
     * Return absolute expiry time (ms since epoch) for the player's spec, or 0 if absent.
     * Useful for the tool response so the LLM/player can see when their state will drop.
     */
    public synchronized long expiresAtMs(@Nonnull UUID player) {
        Entry e = byPlayer.get(player);
        if (e == null || isExpired(e)) return 0L;
        return e.touchedAtMs + TTL_MS;
    }

    /** Drop the player's active spec. No-op if none. */
    public synchronized void clear(@Nonnull UUID player) {
        byPlayer.remove(player);
    }

    /** Test/debug: number of live (non-expired) entries. Forces a sweep. */
    public synchronized int size() {
        byPlayer.values().removeIf(this::isExpired);
        return byPlayer.size();
    }

    private boolean isExpired(@Nonnull Entry e) {
        return clock.millis() - e.touchedAtMs > TTL_MS;
    }

    private record Entry(@Nonnull BuildingSpec spec, long touchedAtMs) {}
}
