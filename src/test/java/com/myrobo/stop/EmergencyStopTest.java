package com.myrobo.stop;

import com.myrobo.stop.EmergencyStop.Change;
import com.myrobo.stop.StopFixtures.MemoryStopStore;
import org.junit.jupiter.api.Test;

import static com.myrobo.stop.StopFixtures.CLOCK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 비상 정지 상태 판단: 기록이 없으면 정상, 읽지 못하면 정지(fail-closed), 환경변수 강제, 이유 필수. */
class EmergencyStopTest {

    private final MemoryStopStore store = new MemoryStopStore();

    private EmergencyStop stop(boolean forced) {
        return new EmergencyStop(store, forced, CLOCK);
    }

    @Test
    void notStoppedWhenNothingIsRecorded() {
        assertFalse(stop(false).isStopped());
    }

    @Test
    void stopThenResume() {
        EmergencyStop s = stop(false);

        Change stopped = s.stop("점검");
        assertTrue(stopped.changed());
        assertTrue(s.isStopped());
        assertEquals("점검", stopped.event().reason());
        assertEquals(CLOCK.instant(), stopped.event().at());

        StopEvent resumed = s.resume("확인 끝");
        assertFalse(resumed.active());
        assertFalse(s.isStopped());
        assertEquals(2, store.events.size());
    }

    @Test
    void stoppingAgainWhileStoppedAddsNoRecord() {
        EmergencyStop s = stop(false);
        s.stop("점검");

        Change again = s.stop("또 점검");

        assertFalse(again.changed());
        assertEquals("점검", again.event().reason());
        assertEquals(1, store.events.size());
    }

    @Test
    void reasonIsRequiredAndBounded() {
        EmergencyStop s = stop(false);

        assertThrows(IllegalArgumentException.class, () -> s.stop(null));
        assertThrows(IllegalArgumentException.class, () -> s.stop("   "));
        assertThrows(IllegalArgumentException.class, () -> s.stop("x".repeat(EmergencyStop.MAX_REASON_LENGTH + 1)));
        assertTrue(store.events.isEmpty());

        s.stop("점검");
        assertThrows(IllegalArgumentException.class, () -> s.resume(" "));
        assertTrue(s.isStopped());
    }

    @Test
    void reasonIsTrimmed() {
        Change c = stop(false).stop("  점검  ");

        assertEquals("점검", c.event().reason());
    }

    @Test
    void anUnreadableStateCountsAsStopped() {
        store.failReads = true;
        EmergencyStop s = stop(false);

        assertTrue(s.isStopped());
        assertTrue(s.status().active());
        assertTrue(s.status().readFailed());
    }

    @Test
    void stoppingStillWorksWhenTheStateCannotBeRead() {
        store.failReads = true;

        Change c = stop(false).stop("DB 장애");

        assertTrue(c.changed());
        assertEquals(1, store.events.size());
    }

    @Test
    void theEnvironmentFlagForcesAStopThatCannotBeResumed() {
        EmergencyStop s = stop(true);

        assertTrue(s.isStopped());
        assertTrue(s.status().forcedByEnv());
        assertThrows(IllegalStateException.class, s::assertResumable);
        assertThrows(IllegalStateException.class, () -> s.resume("풀기"));
    }

    @Test
    void cannotResumeWhenNotStopped() {
        EmergencyStop s = stop(false);

        assertThrows(IllegalStateException.class, s::assertResumable);
        assertThrows(IllegalStateException.class, () -> s.resume("풀기"));
        assertTrue(store.events.isEmpty());
    }

    @Test
    void cannotResumeWhenTheStateCannotBeRead() {
        store.failReads = true;

        assertThrows(IllegalStateException.class, () -> stop(false).resume("풀기"));
    }
}
