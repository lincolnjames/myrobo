package com.myrobo.stop;

import com.myrobo.stop.StopFixtures.FakeUnsentPlans;
import com.myrobo.stop.StopFixtures.MemoryStopStore;
import com.myrobo.stop.StopFixtures.RecordingNotifier;
import com.myrobo.valuation.Drawdown;
import com.myrobo.valuation.Drawdown.Alert;
import com.myrobo.valuation.Drawdown.Level;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static com.myrobo.stop.StopFixtures.CLOCK;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 낙폭이 한도(LIMIT 단계)에 올라서는 순간 한 번만 자동으로 비상 정지. 재개는 사람이 한다. */
class LimitStopTest {

    private static final LocalDate PEAK = LocalDate.of(2026, 11, 3);

    private final MemoryStopStore store = new MemoryStopStore();
    private final RecordingNotifier notifier = new RecordingNotifier();
    private final StopService service =
            new StopService(new EmergencyStop(store, false, CLOCK), new FakeUnsentPlans(), notifier);
    private final LimitStop limitStop = new LimitStop(service, notifier);

    private static Alert up(String action, String pct) {
        return new Alert(Alert.Kind.UP, new Level(2, new BigDecimal("25"), action), new BigDecimal(pct), PEAK);
    }

    @Test
    void reachingTheLimitStopsAutomaticallyWithTheReason() {
        limitStop.accept(up(Drawdown.LIMIT, "25.4"));

        assertEquals(1, store.events.size());
        StopEvent e = store.events.get(0);
        assertTrue(e.active());
        assertTrue(e.reason().contains("낙폭 한도"), e.reason());
        assertTrue(e.reason().contains("자동"), e.reason());
        assertTrue(e.reason().contains("25.4"), e.reason());
        assertEquals(1, notifier.messages.size());
        assertTrue(notifier.messages.get(0).contains("비상 정지"));
    }

    @Test
    void lowerAlertLevelsDoNotStop() {
        limitStop.accept(up("ALERT", "16.2"));
        limitStop.accept(up("STOP_SATELLITE_BUYS", "21.0"));

        assertTrue(store.events.isEmpty());
        assertTrue(notifier.messages.isEmpty());
    }

    @Test
    void aRecoveryNoticeDoesNotStop() {
        limitStop.accept(new Alert(Alert.Kind.RECOVERED, null, new BigDecimal("3.0"), PEAK));

        assertTrue(store.events.isEmpty());
    }

    @Test
    void anAlreadyStoppedSystemIsLeftAsItIs() {
        service.stop("직접 정지");
        notifier.messages.clear();

        limitStop.accept(up(Drawdown.LIMIT, "25.4"));

        assertEquals(1, store.events.size());
        assertEquals("직접 정지", store.events.get(0).reason());
        assertTrue(notifier.messages.isEmpty());
    }

    @Test
    void failingToStopIsReportedToTheUserAndNeverThrown() {
        StopStore broken = new StopStore() {
            @Override
            public Optional<StopEvent> latest() {
                return Optional.empty();
            }

            @Override
            public void append(StopEvent event) {
                throw new IllegalStateException("db down");
            }

            @Override
            public List<StopEvent> recent(int limit) {
                return List.of();
            }
        };
        StopService failing = new StopService(new EmergencyStop(broken, false, CLOCK), new FakeUnsentPlans(), notifier);

        assertDoesNotThrow(() -> new LimitStop(failing, notifier).accept(up(Drawdown.LIMIT, "25.4")));

        assertEquals(1, notifier.messages.size());
        assertTrue(notifier.messages.get(0).contains("직접"), notifier.messages.get(0));
    }
}
