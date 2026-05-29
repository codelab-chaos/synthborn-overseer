package com.codelabchaos.synthoverseer.tools.creator;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link CurrentSpecStore}'s lifecycle contract:
 *
 * <ul>
 *   <li>put / get round-trips by player UUID.</li>
 *   <li>Unknown players get null, not a thrown exception.</li>
 *   <li>Entries auto-expire {@link CurrentSpecStore#TTL_MS} after last touch.</li>
 *   <li>get refreshes the touch timestamp so an active conversation keeps the spec alive.</li>
 *   <li>clear drops the entry deterministically.</li>
 * </ul>
 *
 * Uses a {@link MutableClock} so tests are deterministic — no real-time waits.
 */
class CurrentSpecStoreTest {

    private static final BuildingSpec SAMPLE = new BuildingSpec(
            "test",
            new BuildingSpec.Style("L", "D", List.of("rustic")),
            new BuildingSpec.Footprint(2, 2),
            2,
            new BuildingSpec.Walls("Rock_Stone", null),
            "Rock_Stone",
            new BuildingSpec.Roof(BuildingSpec.Shape.FLAT, "Rock_Stone", 0),
            List.of());

    private static final UUID PLAYER_A = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID PLAYER_B = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Test
    void putThenGetReturnsSameSpec() {
        CurrentSpecStore store = new CurrentSpecStore(fixedClock(0));
        store.put(PLAYER_A, SAMPLE);
        assertEquals(SAMPLE, store.get(PLAYER_A));
    }

    @Test
    void getUnknownPlayerReturnsNull() {
        CurrentSpecStore store = new CurrentSpecStore(fixedClock(0));
        assertNull(store.get(PLAYER_A));
    }

    @Test
    void specsAreIsolatedPerPlayer() {
        CurrentSpecStore store = new CurrentSpecStore(fixedClock(0));
        store.put(PLAYER_A, SAMPLE);
        assertNull(store.get(PLAYER_B), "player B should not see player A's spec");
    }

    @Test
    void entryExpiresAfterTtl() {
        MutableClock clock = new MutableClock(0);
        CurrentSpecStore store = new CurrentSpecStore(clock);
        store.put(PLAYER_A, SAMPLE);

        clock.advanceMs(CurrentSpecStore.TTL_MS + 1);
        assertNull(store.get(PLAYER_A), "entry past TTL should be dropped on get");
        assertEquals(0, store.size(), "expired entry should not count toward size after sweep");
    }

    @Test
    void getRefreshesTtl() {
        // Two long pauses inside the same conversation must not expire the spec, as long as
        // each pause is shorter than TTL. Without the touch-on-read behaviour the second get
        // would expire and lose the conversational state.
        MutableClock clock = new MutableClock(0);
        CurrentSpecStore store = new CurrentSpecStore(clock);
        store.put(PLAYER_A, SAMPLE);

        clock.advanceMs(CurrentSpecStore.TTL_MS - 10_000);
        assertNotNull(store.get(PLAYER_A), "spec should still be live just before TTL");

        clock.advanceMs(CurrentSpecStore.TTL_MS - 10_000);
        assertNotNull(store.get(PLAYER_A),
                "touch-on-read should have reset the TTL — spec must still be live");
    }

    @Test
    void clearDropsEntry() {
        CurrentSpecStore store = new CurrentSpecStore(fixedClock(0));
        store.put(PLAYER_A, SAMPLE);
        store.clear(PLAYER_A);
        assertNull(store.get(PLAYER_A));
    }

    @Test
    void expiresAtMsReturnsAbsoluteTimestamp() {
        MutableClock clock = new MutableClock(1_000_000L);
        CurrentSpecStore store = new CurrentSpecStore(clock);
        store.put(PLAYER_A, SAMPLE);

        long expected = 1_000_000L + CurrentSpecStore.TTL_MS;
        assertEquals(expected, store.expiresAtMs(PLAYER_A));
    }

    @Test
    void expiresAtMsReturnsZeroForAbsentPlayer() {
        CurrentSpecStore store = new CurrentSpecStore(fixedClock(0));
        assertEquals(0L, store.expiresAtMs(PLAYER_A));
    }

    @Test
    void putOverwritesPriorSpec() {
        CurrentSpecStore store = new CurrentSpecStore(fixedClock(0));
        store.put(PLAYER_A, SAMPLE);

        BuildingSpec other = new BuildingSpec(
                "other",
                SAMPLE.style(), SAMPLE.footprint(), 3,
                SAMPLE.walls(), SAMPLE.floor(), SAMPLE.roof(), List.of());
        store.put(PLAYER_A, other);
        assertEquals(other, store.get(PLAYER_A));
        assertTrue(store.get(PLAYER_A).name().equals("other"),
                "overwritten spec should replace, not merge");
    }

    // ----- helpers -----

    private static Clock fixedClock(long millis) {
        return Clock.fixed(Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }

    /** Hand-cranked clock so we can advance time without sleeping. */
    private static final class MutableClock extends Clock {
        private long millis;
        MutableClock(long start) { this.millis = start; }
        void advanceMs(long delta) { this.millis += delta; }
        @Override public long millis() { return millis; }
        @Override public Instant instant() { return Instant.ofEpochMilli(millis); }
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
    }
}
