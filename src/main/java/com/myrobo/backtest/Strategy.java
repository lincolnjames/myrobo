package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.DayContext;
import com.myrobo.portfolio.PlanTypes.OrderLine;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * 백테스트 전략. 하루가 끝날 때(종가 확정 뒤) 다음 거래일에 낼 주문을 정한다.
 *
 * <p>주문은 다음 거래일 시가에 체결된다. 전략은 {@link DayContext}에 담긴 그날까지의 정보만 받으므로
 * 미래를 볼 수 없다.
 */
public interface Strategy {

    String name();

    List<OrderLine> decide(DayContext ctx);

    /** 이름과 함수만으로 전략을 만든다 (테스트·실험용). */
    static Strategy of(String name, Function<DayContext, List<OrderLine>> decider) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(decider, "decider");
        return new Strategy() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public List<OrderLine> decide(DayContext ctx) {
                return decider.apply(ctx);
            }
        };
    }
}
