package com.myrobo.stop;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.List;
import java.util.Objects;

/**
 * 비상 정지 스위치. 켜져 있으면 증권사로 새 주문을 보내지 않는다.
 *
 * <ul>
 *   <li><b>fail-closed</b>: 상태를 읽지 못하면 정지로 본다. DB가 죽어도 주문은 나가지 않는다</li>
 *   <li>환경변수 {@code ROBO_EMERGENCY_STOP=true}로 기동 전에 강제 정지할 수 있다. 이 경우 API로 풀 수 없고
 *       환경변수를 지우고 다시 켜야 한다</li>
 *   <li>정지·재개는 이유가 필수이고, 모든 변경이 기록으로 남는다. 자동으로 풀리는 일은 없다</li>
 * </ul>
 */
public final class EmergencyStop {

    public static final int MAX_REASON_LENGTH = 200;
    private static final Logger log = LoggerFactory.getLogger(EmergencyStop.class);

    /**
     * @param readFailed 상태를 읽지 못해 정지로 간주하는 중
     * @param latest     가장 최근 기록. 없거나 읽지 못했으면 null
     */
    public record Status(boolean active, boolean forcedByEnv, boolean readFailed, StopEvent latest) {
    }

    /** @param changed 이번 호출로 상태가 실제로 바뀌었는지 (이미 정지 중이면 false) */
    public record Change(StopEvent event, boolean changed) {
    }

    private final StopStore store;
    private final boolean forcedByEnv;
    private final Clock clock;

    public EmergencyStop(StopStore store, boolean forcedByEnv, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.forcedByEnv = forcedByEnv;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** 주문을 막아야 하면 true. 읽지 못해도 true. */
    public boolean isStopped() {
        return status().active();
    }

    public Status status() {
        if (forcedByEnv) {
            return new Status(true, true, false, readLatestOrNull());
        }
        try {
            StopEvent latest = store.latest().orElse(null);
            return new Status(latest != null && latest.active(), false, false, latest);
        } catch (RuntimeException e) {
            log.error("비상 정지 상태를 읽지 못해 정지로 간주함", e);
            return new Status(true, false, true, null);
        }
    }

    /** 최근 기록(최신순). 읽지 못하면 빈 목록. */
    public List<StopEvent> recent(int limit) {
        try {
            return store.recent(limit);
        } catch (RuntimeException e) {
            log.error("비상 정지 기록 목록을 읽지 못함", e);
            return List.of();
        }
    }

    /** 정지한다. 이미 정지 중이면 기록을 늘리지 않는다. 상태를 읽지 못해도 정지는 기록한다. */
    public Change stop(String reason) {
        String why = checkReason(reason);
        StopEvent current = readLatestOrNull();
        if (current != null && current.active()) {
            return new Change(current, false);
        }
        StopEvent event = new StopEvent(true, why, clock.instant());
        store.append(event);
        return new Change(event, true);
    }

    /** 재개할 수 있는 상태인지 확인한다. 아니면 IllegalStateException. */
    public void assertResumable() {
        if (forcedByEnv) {
            throw new IllegalStateException("환경변수 ROBO_EMERGENCY_STOP으로 강제 정지 중이라 여기서 풀 수 없어요. 환경변수를 지우고 앱을 다시 켜세요");
        }
        Status s = status();
        if (s.readFailed()) {
            throw new IllegalStateException("정지 상태를 읽지 못해 재개할 수 없어요");
        }
        if (!s.active()) {
            throw new IllegalStateException("정지 중이 아니에요");
        }
    }

    /** 재개한다. */
    public StopEvent resume(String reason) {
        String why = checkReason(reason);
        assertResumable();
        StopEvent event = new StopEvent(false, why, clock.instant());
        store.append(event);
        return event;
    }

    private StopEvent readLatestOrNull() {
        try {
            return store.latest().orElse(null);
        } catch (RuntimeException e) {
            log.error("비상 정지 기록을 읽지 못함", e);
            return null;
        }
    }

    private static String checkReason(String reason) {
        String why = reason == null ? "" : reason.strip();
        if (why.isEmpty()) {
            throw new IllegalArgumentException("이유를 적어야 해요");
        }
        if (why.length() > MAX_REASON_LENGTH) {
            throw new IllegalArgumentException("이유는 " + MAX_REASON_LENGTH + "자 이하로 적어요");
        }
        return why;
    }
}
