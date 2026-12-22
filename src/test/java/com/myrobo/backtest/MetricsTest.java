package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.DailyPoint;
import com.myrobo.backtest.BacktestTypes.Trade;
import com.myrobo.portfolio.PlanTypes.Side;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static com.myrobo.backtest.Fixtures.d;
import static org.assertj.core.api.Assertions.assertThat;

class MetricsTest {

    private static DailyPoint p(String date, String equity) {
        return new DailyPoint(LocalDate.parse(date), d(equity));
    }

    @Test
    void 총수익과_최대_낙폭을_계산한다() {
        List<DailyPoint> curve = List.of(p("2024-01-02", "100"), p("2024-01-03", "110"),
                p("2024-01-04", "99"), p("2024-01-05", "121"));

        Metrics m = Metrics.of(curve, List.of());

        assertThat(m.totalReturnPct()).isEqualByComparingTo("21.0000");
        assertThat(m.maxDrawdownPct()).isEqualByComparingTo("10.0000"); // 110 → 99
        assertThat(m.tradingDays()).isEqualTo(4);
    }

    @Test
    void 연환산_수익률은_기간으로_환산한다() {
        List<DailyPoint> curve = List.of(p("2024-01-01", "100"), p("2025-01-01", "121"));

        Metrics m = Metrics.of(curve, List.of());

        assertThat(m.cagrPct().doubleValue()).isBetween(20.9, 21.0);
    }

    @Test
    void 변동이_없으면_변동성과_샤프는_0이다() {
        List<DailyPoint> curve = List.of(p("2024-01-02", "100"), p("2024-01-03", "100"), p("2024-01-04", "100"));

        Metrics m = Metrics.of(curve, List.of());

        assertThat(m.volatilityPct()).isEqualByComparingTo("0");
        assertThat(m.sharpe()).isEqualByComparingTo("0");
        assertThat(m.maxDrawdownPct()).isEqualByComparingTo("0");
    }

    @Test
    void 거래_횟수와_회전율을_센다() {
        List<DailyPoint> curve = List.of(p("2024-01-01", "1000"), p("2025-01-01", "1000"));
        List<Trade> trades = List.of(
                new Trade(LocalDate.parse("2024-02-01"), Side.BUY, "AAA", 10, d("50")),
                new Trade(LocalDate.parse("2024-03-01"), Side.SELL, "AAA", 10, d("50")));

        Metrics m = Metrics.of(curve, trades);

        assertThat(m.tradeCount()).isEqualTo(2);
        // 매수+매도 합계 1000 ÷ 평균 평가액 1000 ÷ 약 1년 ≈ 100%
        assertThat(m.turnoverPct().doubleValue()).isBetween(99.0, 101.0);
    }

    @Test
    void 점이_둘_미만이면_모두_0이다() {
        Metrics m = Metrics.of(List.of(p("2024-01-02", "100")), List.of());

        assertThat(m.totalReturnPct()).isEqualByComparingTo("0");
        assertThat(m.cagrPct()).isEqualByComparingTo("0");
        assertThat(m.tradingDays()).isEqualTo(1);
    }
}
