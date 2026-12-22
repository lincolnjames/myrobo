package com.myrobo.stop;

import com.myrobo.stop.StopFixtures.FakeUnsentPlans;
import com.myrobo.stop.StopFixtures.MemoryStopStore;
import com.myrobo.stop.StopFixtures.RecordingNotifier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.myrobo.stop.StopFixtures.CLOCK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 정지·재개 흐름: 알림, 재개 때 정지 전에 만든 미전송 주문안 만료, 실패하면 재개하지 않음. */
class StopServiceTest {

    private final MemoryStopStore store = new MemoryStopStore();
    private final FakeUnsentPlans plans = new FakeUnsentPlans();
    private final RecordingNotifier notifier = new RecordingNotifier();

    private StopService service(boolean forced) {
        return new StopService(new EmergencyStop(store, forced, CLOCK), plans, notifier);
    }

    @Test
    void stoppingNotifiesOnlyWhenTheStateActuallyChanged() {
        StopService s = service(false);

        StopService.Result first = s.stop("점검");
        StopService.Result second = s.stop("점검");

        assertTrue(first.changed());
        assertFalse(second.changed());
        assertEquals(1, notifier.messages.size());
        assertTrue(notifier.messages.get(0).contains("비상 정지"));
        assertTrue(notifier.messages.get(0).contains("점검"));
    }

    @Test
    void resumingExpiresUnsentPlansAndNotifies() {
        StopService s = service(false);
        s.stop("점검");
        plans.withUnsent(7, 8);

        StopService.Result r = s.resume("확인 끝");

        assertEquals(List.of(7L, 8L), plans.expired);
        assertEquals(2, r.expiredPlans());
        assertFalse(r.event().active());
        assertEquals(2, notifier.messages.size());
        assertTrue(notifier.messages.get(1).contains("재개"));
        assertTrue(notifier.messages.get(1).contains("2"));
    }

    @Test
    void resumingWithNothingUnsentExpiresNothing() {
        StopService s = service(false);
        s.stop("점검");

        StopService.Result r = s.resume("확인 끝");

        assertEquals(0, r.expiredPlans());
        assertTrue(plans.expired.isEmpty());
    }

    @Test
    void doesNotResumeWhenExpiringAPlanFails() {
        StopService s = service(false);
        s.stop("점검");
        plans.withUnsent(7, 8);
        plans.failOn = 8L;

        assertThrows(IllegalStateException.class, () -> s.resume("확인 끝"));

        // 재개 기록이 없고 여전히 정지 상태라서 주문은 나가지 않는다
        assertEquals(1, store.events.size());
        assertTrue(new EmergencyStop(store, false, CLOCK).isStopped());
    }

    @Test
    void resumingWhenNotStoppedTouchesNoPlan() {
        StopService s = service(false);
        plans.withUnsent(7);

        assertThrows(IllegalStateException.class, () -> s.resume("확인 끝"));

        assertTrue(plans.expired.isEmpty());
        assertTrue(notifier.messages.isEmpty());
    }

    @Test
    void anEnvironmentForcedStopCannotBeResumedAndTouchesNoPlan() {
        StopService s = service(true);
        plans.withUnsent(7);

        assertThrows(IllegalStateException.class, () -> s.resume("확인 끝"));

        assertTrue(plans.expired.isEmpty());
    }

    @Test
    void viewShowsStateAndHistoryNewestFirst() {
        StopService s = service(false);
        s.stop("점검");
        s.resume("확인 끝");

        StopService.View v = s.view(10);

        assertFalse(v.active());
        assertEquals("확인 끝", v.latest().reason());
        assertEquals(2, v.recent().size());
        assertEquals("확인 끝", v.recent().get(0).reason());
    }
}
