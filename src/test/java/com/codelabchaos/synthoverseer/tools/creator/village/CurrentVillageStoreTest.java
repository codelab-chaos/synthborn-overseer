package com.codelabchaos.synthoverseer.tools.creator.village;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Pins {@link CurrentVillageStore}'s lifecycle contract — same shape of test as
 * {@code CurrentSpecStoreTest}.
 */
class CurrentVillageStoreTest {

    private static final VillagePlan SAMPLE = new VillagePlan(
            "hamlet", "test hamlet",
            new VillagePlan.StyleTheme("Test", "Test description", List.of("rustic")),
            new int[]{0, 64, 0}, 30, null,
            List.of(new VillagePlan.Building("h", "x/y", "central", VillagePlan.Facing.CENTRAL, 4)),
            null);

    private static final UUID PLAYER_A = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID PLAYER_B = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private static Clock fixedClock(long millis) {
        return Clock.fixed(Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }

    private static final class MutableClock extends Clock {
        private long millis;
        MutableClock(long start) { this.millis = start; }
        void advanceMs(long delta) { this.millis += delta; }
        @Override public long millis() { return millis; }
        @Override public Instant instant() { return Instant.ofEpochMilli(millis); }
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
    }

    @Test
    void putThenGetReturnsSamePlan() {
        CurrentVillageStore store = new CurrentVillageStore(fixedClock(0));
        store.put(PLAYER_A, SAMPLE);
        assertEquals(SAMPLE, store.get(PLAYER_A));
    }

    @Test
    void getUnknownPlayerReturnsNull() {
        CurrentVillageStore store = new CurrentVillageStore(fixedClock(0));
        assertNull(store.get(PLAYER_A));
    }

    @Test
    void plansAreIsolatedPerPlayer() {
        CurrentVillageStore store = new CurrentVillageStore(fixedClock(0));
        store.put(PLAYER_A, SAMPLE);
        assertNull(store.get(PLAYER_B));
    }

    @Test
    void entryExpiresAfterTtl() {
        MutableClock clock = new MutableClock(0);
        CurrentVillageStore store = new CurrentVillageStore(clock);
        store.put(PLAYER_A, SAMPLE);
        clock.advanceMs(CurrentVillageStore.TTL_MS + 1);
        assertNull(store.get(PLAYER_A));
        assertEquals(0, store.size());
    }

    @Test
    void getRefreshesTtl() {
        MutableClock clock = new MutableClock(0);
        CurrentVillageStore store = new CurrentVillageStore(clock);
        store.put(PLAYER_A, SAMPLE);
        clock.advanceMs(CurrentVillageStore.TTL_MS - 10_000);
        assertNotNull(store.get(PLAYER_A));
        clock.advanceMs(CurrentVillageStore.TTL_MS - 10_000);
        assertNotNull(store.get(PLAYER_A),
                "touch-on-read should reset TTL — plan must still be live");
    }

    @Test
    void clearDropsEntry() {
        CurrentVillageStore store = new CurrentVillageStore(fixedClock(0));
        store.put(PLAYER_A, SAMPLE);
        store.clear(PLAYER_A);
        assertNull(store.get(PLAYER_A));
    }

    @Test
    void expiresAtMsReturnsAbsoluteTimestamp() {
        MutableClock clock = new MutableClock(1_000_000L);
        CurrentVillageStore store = new CurrentVillageStore(clock);
        store.put(PLAYER_A, SAMPLE);
        assertEquals(1_000_000L + CurrentVillageStore.TTL_MS, store.expiresAtMs(PLAYER_A));
    }
}
