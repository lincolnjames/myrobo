package com.myrobo.stop;

import com.myrobo.ops.Notifier;
import com.myrobo.valuation.Drawdown;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.RoundingMode;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 낙폭이 한도(LIMIT 단계)에 올라서는 순간 비상 정지를 자동으로 켠다.
 *
 * <ul>
 *   <li>경보가 <b>UP이고 LIMIT 단계일 때만</b> 정지한다. 낮은 단계 경보나 회복 알림에는 아무것도 하지 않는다</li>
 *   <li>경보 UP은 단계가 오를 때만 나오므로, 사람이 재개한 뒤 같은 한도 위에 머물러도 매일 다시 정지하지 않는다.
 *       한도 아래로 충분히 회복한 뒤 다시 닿으면 그때 다시 정지한다</li>
 *   <li>정지만 자동이고 <b>재개는 사람이</b> 한다. 이미 정지 중이면 아무것도 하지 않는다</li>
 *   <li>정지에 실패해도 예외를 던지지 않는다(일일 작업을 멈추지 않는다). 대신 사람에게 직접 정지하라고 알린다</li>
 * </ul>
 */
public final class LimitStop implements Consumer<Drawdown.Alert> {

    private static final Logger log = LoggerFactory.getLogger(LimitStop.class);
    private static final String TAG = "[myrobo] ";

    private final StopService stop;
    private final Notifier notifier;

    public LimitStop(StopService stop, Notifier notifier) {
        this.stop = Objects.requireNonNull(stop, "stop");
        this.notifier = Objects.requireNonNull(notifier, "notifier");
    }

    @Override
    public void accept(Drawdown.Alert alert) {
        if (alert.kind() != Drawdown.Alert.Kind.UP || alert.level() == null
                || !Drawdown.LIMIT.equals(alert.level().action())) {
            return;
        }
        String reason = "낙폭 한도 도달 (자동): 낙폭 " + alert.drawdownPct().setScale(1, RoundingMode.HALF_UP) + "%";
        try {
            stop.stop(reason);
        } catch (RuntimeException e) {
            log.error("낙폭 한도 도달 — 비상 정지를 자동으로 켜지 못함", e);
            notifier.send(TAG + "[주의] 낙폭이 한도에 닿았는데 비상 정지를 자동으로 켜지 못했어요. "
                    + "직접 정지해 주세요 (tools\\emergency-stop.ps1 stop -Reason \"...\").");
        }
    }
}
