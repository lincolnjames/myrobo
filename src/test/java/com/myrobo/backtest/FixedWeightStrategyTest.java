package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.DayContext;
import com.myrobo.backtest.BacktestTypes.Portfolio;
import com.myrobo.portfolio.PlanTypes.OrderLine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static com.myrobo.backtest.Fixtures.d;
import static org.assertj.core.api.Assertions.assertThat;

class FixedWeightStrategyTest {

    private static final Map<String, BigDecimal> WEIGHTS = Map.of("AAA", d("0.6"), "BBB", d("0.4"));
    private static final Map<String, BigDecimal> PRICES = Map.of("AAA", d("100"), "BBB", d("50"));

    private static DayContext ctx(Map<String, Long> held, String cash, boolean monthStart) {
        return new DayContext(LocalDate.parse("2024-03-04"), PRICES, new Portfolio(held, d(cash)), monthStart, false);
    }

    private static List<String> text(List<OrderLine> lines) {
        return lines.stream().map(l -> l.side() + ":" + l.symbol() + ":" + l.qty()).toList();
    }

    @Test
    void 단순_보유는_처음_한_번만_목표_비중으로_산다() {
        Strategy s = FixedWeightStrategy.buyAndHold(WEIGHTS);

        List<OrderLine> first = s.decide(ctx(Map.of(), "10000", true));
        List<OrderLine> later = s.decide(ctx(Map.of("AAA", 60L, "BBB", 80L), "0", true));

        assertThat(text(first)).containsExactlyInAnyOrder("BUY:AAA:60", "BUY:BBB:80");
        assertThat(later).isEmpty();
    }

    @Test
    void 월간_리밸런싱은_월의_첫_거래일에만_목표_비중으로_되돌린다() {
        Strategy s = FixedWeightStrategy.monthlyRebalance(WEIGHTS);
        Map<String, Long> drifted = Map.of("AAA", 80L, "BBB", 40L); // 8000 / 2000 → 목표 6000 / 4000

        List<OrderLine> onMonthStart = s.decide(ctx(drifted, "0", true));
        List<OrderLine> otherDay = s.decide(ctx(drifted, "0", false));

        assertThat(text(onMonthStart)).containsExactly("SELL:AAA:20", "BUY:BBB:40");
        assertThat(otherDay).isEmpty();
    }

    @Test
    void 목표와_같으면_주문이_없다() {
        Strategy s = FixedWeightStrategy.monthlyRebalance(WEIGHTS);

        assertThat(s.decide(ctx(Map.of("AAA", 60L, "BBB", 80L), "0", true))).isEmpty();
    }

    @Test
    void 비중_합이_1이_아니면_거부한다() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> FixedWeightStrategy.buyAndHold(Map.of("AAA", d("0.5"), "BBB", d("0.4"))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
