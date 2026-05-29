package com.codelabchaos.synthoverseer.tools.creator.village;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Per-player conversation memory for the Epic D village design loop (Story 4.16) — the
 * village analogue of {@code CurrentSpecStore}. Stores the most recent
 * {@link VillagePlan} a player has proposed until they materialise it or it ages out.
 *
 * <h2>Lifetime</h2>
 *
 * Entries auto-expire {@link #TTL_MS} after the last touch ({@code put} or {@code get}).
 * Default 30 min — long enough for a back-and-forth village-design conversation, short
 * enough that a forgotten plan from yesterday doesn't surprise the player when they next
 * say "build it." In-memory only; cleared on plugin shutdown.
 *
 * <h2>Why a separate store from CurrentSpecStore</h2>
 *
 * They serve different lifecycles. A player could simultaneously be designing a single
 * building (active spec) AND a village (active plan). Materializing the building doesn't
 * affect the village plan; revising the village doesn't touch the spec. One store per
 * concept keeps the per-store cleanup decisions clean.
 *
 * <h2>Threading</h2>
 *
 * Coarse {@code synchronized} on the map. Volumes are low (one put per propose, one get
 * per materialize), so a single mutex is fine. Same pattern as {@code CurrentSpecStore}
 * and {@code PlacementJournal}.
 */
public final class CurrentVillageStore {

    public static final long TTL_MS = TimeUnit.MINUTES.toMillis(30);

    private final Map<UUID, Entry> byPlayer = new HashMap<>();
    private final Clock clock;

    public CurrentVillageStore() {
        this(Clock.systemUTC());
    }

    /** Test-only: inject a clock so TTL behaviour is deterministic. */
    public CurrentVillageStore(@Nonnull Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Insert or replace the active plan for a player. Resets the TTL. */
    public synchronized void put(@Nonnull UUID player, @Nonnull VillagePlan plan) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(plan, "plan");
        byPlayer.put(player, new Entry(plan, clock.millis()));
    }

    /** Return the active plan for a player or {@code null} if absent / expired. */
    @Nullable
    public synchronized VillagePlan get(@Nonnull UUID player) {
        Entry e = byPlayer.get(player);
        if (e == null) return null;
        if (isExpired(e)) {
            byPlayer.remove(player);
            return null;
        }
        // Touch on read so an active conversation keeps the plan alive.
        byPlayer.put(player, new Entry(e.plan, clock.millis()));
        return e.plan;
    }

    /** Absolute expiry time (ms since epoch) for the player's plan, or 0 if absent. */
    public synchronized long expiresAtMs(@Nonnull UUID player) {
        Entry e = byPlayer.get(player);
        if (e == null || isExpired(e)) return 0L;
        return e.touchedAtMs + TTL_MS;
    }

    /** Drop the player's active plan. No-op if none. */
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

    private record Entry(@Nonnull VillagePlan plan, long touchedAtMs) {}
}
