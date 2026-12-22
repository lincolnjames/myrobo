package com.myrobo.stop;

import com.myrobo.ops.Notifier;

import java.util.List;
import java.util.Objects;

/**
 * 정지·재개 흐름. 알림을 보내고, 재개할 때 정지 전에 만든 미전송 주문안을 만료시킨다.
 *
 * <p>재개 순서: 재개 가능한지 확인 → <b>아직 정지된 상태에서</b> 미전송 주문안을 만료 → 재개 기록.
 * 만료에 실패하면 재개하지 않으므로, 오래된 주문안이 정지가 풀리자마자 전송되는 일이 없다.
 * 알림에는 이유와 건수만 담고 금액·계좌 정보는 넣지 않는다.
 */
public final class StopService {

    private static final String TAG = "[myrobo] ";

    /** 증권사로 아직 한 번도 보내지 않은(전송 시도 기록이 없는) 발송된 주문안. */
    public interface UnsentPlans {
        List<Long> unsentSentPlanIds();

        void expire(long planId);
    }

    /** @param expiredPlans 재개 때 만료시킨 주문안 수. 정지 호출이면 0 */
    public record Result(StopEvent event, boolean changed, int expiredPlans) {
    }

    /** 조회 응답. recent는 최신순. */
    public record View(boolean active, boolean forcedByEnv, boolean readFailed, StopEvent latest,
                       List<StopEvent> recent) {
    }

    private final EmergencyStop stop;
    private final UnsentPlans plans;
    private final Notifier notifier;

    public StopService(EmergencyStop stop, UnsentPlans plans, Notifier notifier) {
        this.stop = Objects.requireNonNull(stop, "stop");
        this.plans = Objects.requireNonNull(plans, "plans");
        this.notifier = Objects.requireNonNull(notifier, "notifier");
    }

    public Result stop(String reason) {
        EmergencyStop.Change c = stop.stop(reason);
        if (c.changed()) {
            notifier.send(TAG + "[주의] 비상 정지: 증권사로 새 주문을 보내지 않아요. 이유: " + c.event().reason()
                    + "\n주문안 계산·알림·체결 반영은 계속 돌아요. 풀려면 재개 요청이 필요해요.");
        }
        return new Result(c.event(), c.changed(), 0);
    }

    public Result resume(String reason) {
        stop.assertResumable();
        List<Long> unsent = plans.unsentSentPlanIds();
        for (long id : unsent) {
            plans.expire(id);
        }
        StopEvent event = stop.resume(reason);
        notifier.send(TAG + "비상 정지를 풀었어요. 증권사 주문 전송을 재개해요. 이유: " + event.reason()
                + (unsent.isEmpty() ? "" : "\n정지 전에 만든 미전송 주문안 " + unsent.size() + "건은 만료시켰어요. 새로 계산해요."));
        return new Result(event, true, unsent.size());
    }

    public View view(int recent) {
        EmergencyStop.Status s = stop.status();
        return new View(s.active(), s.forcedByEnv(), s.readFailed(), s.latest(), stop.recent(recent));
    }
}
