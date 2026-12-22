package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.DayContext;
import com.myrobo.plan.PlanDecider;
import com.myrobo.portfolio.Plan;
import com.myrobo.portfolio.PlanInput;
import com.myrobo.portfolio.PlanTypes.Action;
import com.myrobo.portfolio.PlanTypes.Mode;
import com.myrobo.portfolio.PlanTypes.OrderLine;
import com.myrobo.portfolio.RebalancePlanner;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 현재 운영 규칙 전략. 운영과 같은 경로({@link PlanDecider} → {@link RebalancePlanner})를 그대로 호출한다.
 *
 * <p>정기 점검일(rebalanceDay)은 월의 첫 거래일, 분할 주문일(splitDay)은 주의 첫 거래일로 본다
 * (운영의 {@code TradingSchedule}과 같은 의미). 달러만 다루는 시뮬레이션이라 원화 현금은 0이고
 * 환율은 값이 쓰이지 않는 자리 표시자다.
 */
public final class CoreRulesStrategy implements Strategy {

    /** 환전이 없는 달러 전용 시뮬레이션이라 계산에 쓰이지 않는 값. */
    static final BigDecimal FX_PLACEHOLDER = BigDecimal.ONE;
    private static final int NEXT_SPLIT_NOTE_DAYS = 7;

    private final RebalancePlanner planner;
    private final Map<String, BigDecimal> targets;
    private final Set<String> whitelist;
    private final BigDecimal maxPlanPct;

    public CoreRulesStrategy(RebalancePlanner planner, Map<String, BigDecimal> targets, Set<String> whitelist,
                             BigDecimal maxPlanPct) {
        this.planner = Objects.requireNonNull(planner, "planner");
        this.targets = Map.copyOf(targets);
        this.whitelist = Set.copyOf(whitelist);
        this.maxPlanPct = Objects.requireNonNull(maxPlanPct, "maxPlanPct");
    }

    @Override
    public String name() {
        return "현재 규칙";
    }

    @Override
    public List<OrderLine> decide(DayContext ctx) {
        PlanInput normal = new PlanInput(ctx.date(), ctx.firstTradingDayOfMonth(), Mode.NORMAL, true,
                targets, whitelist, ctx.prices(), ctx.portfolio().holdings(), ctx.portfolio().cashUsd(),
                BigDecimal.ZERO, FX_PLACEHOLDER);
        Plan plan = PlanDecider.decide(planner, normal, ctx.firstTradingDayOfWeek(),
                ctx.date().plusDays(NEXT_SPLIT_NOTE_DAYS), maxPlanPct).plan();
        if (plan.action() == Action.ERROR) {
            throw new IllegalStateException("엔진 오류 " + ctx.date() + " " + plan.reason() + ": " + plan.detail());
        }
        return plan.lines();
    }
}
