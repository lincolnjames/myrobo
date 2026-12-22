package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.DayContext;
import com.myrobo.backtest.BacktestTypes.Portfolio;
import com.myrobo.plan.PlanDecider;
import com.myrobo.portfolio.Plan;
import com.myrobo.portfolio.PlanInput;
import com.myrobo.portfolio.PlanTypes.Mode;
import com.myrobo.portfolio.PlanTypes.OrderLine;
import com.myrobo.portfolio.PlanTypes.PlannerConfig;
import com.myrobo.portfolio.RebalancePlanner;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.myrobo.backtest.Fixtures.d;
import static org.assertj.core.api.Assertions.assertThat;

/** 운영 엔진과 같은 입력이면 같은 주문이 나와야 한다. */
class CoreRulesStrategyTest {

    private static final Map<String, BigDecimal> TARGETS =
            Map.of("VTI", d("0.35"), "SCHR", d("0.30"), "GLDM", d("0.10"), "BIL", d("0.25"));
    private static final Set<String> WHITELIST = Set.of("VTI", "SCHR", "GLDM", "BIL");
    private static final Map<String, BigDecimal> PRICES =
            Map.of("VTI", d("250"), "SCHR", d("25"), "GLDM", d("60"), "BIL", d("91"));
    private static final BigDecimal MAX_PLAN_PCT = d("25");
    private static final LocalDate DAY = LocalDate.parse("2024-03-04");

    private static CoreRulesStrategy strategy() {
        return new CoreRulesStrategy(new RebalancePlanner(PlannerConfig.defaults()), TARGETS, WHITELIST, MAX_PLAN_PCT);
    }

    private static List<OrderLine> operational(Map<String, Long> held, String cash, boolean month, boolean week) {
        PlanInput in = new PlanInput(DAY, month, Mode.NORMAL, true, TARGETS, WHITELIST, PRICES, held,
                d(cash), BigDecimal.ZERO, CoreRulesStrategy.FX_PLACEHOLDER);
        Plan plan = PlanDecider.decide(new RebalancePlanner(PlannerConfig.defaults()), in, week,
                DAY.plusDays(7), MAX_PLAN_PCT).plan();
        return plan.lines();
    }

    @Test
    void 운영_엔진과_같은_입력이면_같은_주문을_낸다() {
        Map<String, Long> held = Map.of("BIL", 100L);
        DayContext ctx = new DayContext(DAY, PRICES, new Portfolio(held, d("1000")), true, true);

        List<OrderLine> fromStrategy = strategy().decide(ctx);

        assertThat(fromStrategy).isNotEmpty();
        assertThat(fromStrategy).isEqualTo(operational(held, "1000", true, true));
    }

    @Test
    void 분할일이_아니면_큰_주문안은_기다린다() {
        Map<String, Long> held = Map.of("BIL", 100L);
        DayContext ctx = new DayContext(DAY, PRICES, new Portfolio(held, d("1000")), false, false);

        assertThat(strategy().decide(ctx)).isEmpty();
        assertThat(operational(held, "1000", false, false)).isEmpty();
    }

    @Test
    void 이미_목표_비중이면_주문이_없다() {
        // 총 10000: VTI 3500(14주), SCHR 3000(120주), GLDM 1000(약 16.7주 → 16주), BIL 2500(약 27.5주 → 27주)
        Map<String, Long> held = Map.of("VTI", 14L, "SCHR", 120L, "GLDM", 16L, "BIL", 27L);
        DayContext ctx = new DayContext(DAY, PRICES, new Portfolio(held, d("40")), false, false);

        assertThat(strategy().decide(ctx)).isEmpty();
    }
}
