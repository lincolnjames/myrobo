package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.Bar;
import com.myrobo.backtest.BacktestTypes.DayContext;
import com.myrobo.backtest.BacktestTypes.Result;
import com.myrobo.backtest.BacktestTypes.Trade;
import com.myrobo.portfolio.PlanTypes.OrderLine;
import com.myrobo.portfolio.PlanTypes.Side;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.myrobo.backtest.Fixtures.bar;
import static com.myrobo.backtest.Fixtures.d;
import static com.myrobo.backtest.Fixtures.series;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BacktestEngineTest {

    private static OrderLine buy(String symbol, long qty) {
        return new OrderLine(Side.BUY, symbol, qty, BigDecimal.ZERO);
    }

    private static OrderLine sell(String symbol, long qty) {
        return new OrderLine(Side.SELL, symbol, qty, BigDecimal.ZERO);
    }

    @Test
    void 결정한_다음_거래일의_수정_시가로_체결한다() {
        Bar d1 = bar("2024-01-02", "100", "100");
        Bar d2 = new Bar(LocalDate.parse("2024-01-03"), d("50"), d("100"), d("90")); // 수정 시가 = 50 × 90/100 = 45
        Bar d3 = bar("2024-01-04", "95", "95");
        Strategy s = Strategy.of("buy-once",
                ctx -> ctx.date().equals(d1.date()) ? List.of(buy("AAA", 10)) : List.of());

        Result r = BacktestEngine.run(s, Map.of("AAA", List.of(d1, d2, d3)), d("10000"), d1.date(), d3.date());

        assertThat(r.trades()).hasSize(1);
        Trade t = r.trades().get(0);
        assertThat(t.date()).isEqualTo(d2.date());
        assertThat(t.price()).isEqualByComparingTo("45");
        assertThat(t.qty()).isEqualTo(10);
    }

    @Test
    void 평가액은_수정_종가로_계산한다() {
        Bar d1 = bar("2024-01-02", "100", "100");
        Bar d2 = bar("2024-01-03", "100", "100");
        Bar d3 = bar("2024-01-04", "95", "95");
        Strategy s = Strategy.of("buy-once",
                ctx -> ctx.date().equals(d1.date()) ? List.of(buy("AAA", 10)) : List.of());

        Result r = BacktestEngine.run(s, Map.of("AAA", List.of(d1, d2, d3)), d("10000"), d1.date(), d3.date());

        // 3일째: 현금 10000 − 1000 + 주식 10주 × 95
        assertThat(r.curve().get(2).equityUsd()).isEqualByComparingTo("9950");
        assertThat(r.curve().get(0).equityUsd()).isEqualByComparingTo("10000");
    }

    @Test
    void 결정일에는_그날까지의_가격만_본다() {
        List<Bar> aaa = series("2024-01-02", "100", "101", "102", "103");
        List<String> seen = new ArrayList<>();
        Strategy s = Strategy.of("spy", ctx -> {
            Bar today = aaa.stream().filter(b -> b.date().equals(ctx.date())).findFirst().orElseThrow();
            assertThat(ctx.prices().get("AAA")).isEqualByComparingTo(today.adjClose());
            seen.add(ctx.date().toString());
            return List.of();
        });

        BacktestEngine.run(s, Map.of("AAA", aaa), d("1000"), aaa.get(0).date(), aaa.get(3).date());

        assertThat(seen).containsExactly("2024-01-02", "2024-01-03", "2024-01-04", "2024-01-05");
    }

    @Test
    void 마지막_날의_주문은_체결되지_않는다() {
        List<Bar> aaa = series("2024-01-02", "100", "100");
        Strategy s = Strategy.of("late", ctx -> List.of(buy("AAA", 1)));

        Result r = BacktestEngine.run(s, Map.of("AAA", aaa), d("1000"), aaa.get(0).date(), aaa.get(1).date());

        // 첫날 주문은 둘째 날 체결, 둘째 날(마지막) 주문은 체결되지 않는다
        assertThat(r.trades()).hasSize(1);
    }

    @Test
    void 매도를_먼저_체결해_그_대금으로_매수한다() {
        List<Bar> yyy = series("2024-01-02", "100", "100", "100");
        List<Bar> xxx = series("2024-01-02", "100", "100", "100");
        Strategy s = Strategy.of("swap", ctx -> {
            if (ctx.date().equals(LocalDate.parse("2024-01-02"))) {
                return List.of(buy("YYY", 10));
            }
            if (ctx.date().equals(LocalDate.parse("2024-01-03"))) {
                return List.of(buy("XXX", 10), sell("YYY", 10)); // 매수가 앞에 있어도 매도 먼저
            }
            return List.of();
        });

        Result r = BacktestEngine.run(s, Map.of("YYY", yyy, "XXX", xxx), d("1000"),
                yyy.get(0).date(), yyy.get(2).date());

        assertThat(r.trades()).extracting(t -> t.side() + ":" + t.symbol() + ":" + t.qty())
                .containsExactly("BUY:YYY:10", "SELL:YYY:10", "BUY:XXX:10");
    }

    @Test
    void 현금보다_많이_사려고_하면_살_수_있는_만큼만_산다() {
        List<Bar> aaa = series("2024-01-02", "100", "100", "100");
        Strategy s = Strategy.of("greedy",
                ctx -> ctx.date().equals(aaa.get(0).date()) ? List.of(buy("AAA", 1000)) : List.of());

        Result r = BacktestEngine.run(s, Map.of("AAA", aaa), d("1050"), aaa.get(0).date(), aaa.get(2).date());

        assertThat(r.trades()).hasSize(1);
        assertThat(r.trades().get(0).qty()).isEqualTo(10);
    }

    @Test
    void 보유보다_많이_팔려고_하면_가진_만큼만_판다() {
        List<Bar> aaa = series("2024-01-02", "100", "100", "100", "100");
        Strategy s = Strategy.of("oversell", ctx -> {
            if (ctx.date().equals(aaa.get(0).date())) {
                return List.of(buy("AAA", 5));
            }
            if (ctx.date().equals(aaa.get(1).date())) {
                return List.of(sell("AAA", 50));
            }
            return List.of();
        });

        Result r = BacktestEngine.run(s, Map.of("AAA", aaa), d("1000"), aaa.get(0).date(), aaa.get(3).date());

        assertThat(r.trades()).extracting(Trade::qty).containsExactly(5L, 5L);
    }

    @Test
    void 모든_종목에_일봉이_있는_날만_쓴다() {
        List<Bar> aaa = series("2024-01-02", "100", "100", "100");
        List<Bar> bbb = List.of(aaa.get(0), aaa.get(2)); // 둘째 날 없음
        Strategy s = Strategy.of("noop", ctx -> List.of());

        Result r = BacktestEngine.run(s, Map.of("AAA", aaa, "BBB", bbb), d("1000"),
                aaa.get(0).date(), aaa.get(2).date());

        assertThat(r.curve()).extracting(p -> p.date().toString()).containsExactly("2024-01-02", "2024-01-04");
    }

    @Test
    void 월과_주의_첫_거래일을_알려_준다() {
        List<Bar> aaa = List.of(bar("2024-01-31", "100", "100"), bar("2024-02-01", "100", "100"),
                bar("2024-02-02", "100", "100"), bar("2024-02-05", "100", "100"));
        List<String> flags = new ArrayList<>();
        Strategy s = Strategy.of("flags", ctx -> {
            flags.add(flag(ctx));
            return List.of();
        });

        BacktestEngine.run(s, Map.of("AAA", aaa), d("1000"), aaa.get(0).date(), aaa.get(3).date());

        assertThat(flags).containsExactly("월O주O", "월O주X", "월X주X", "월X주O");
    }

    @Test
    void 기간_안에_일봉이_없으면_거부한다() {
        List<Bar> aaa = series("2024-01-02", "100");
        Strategy s = Strategy.of("noop", ctx -> List.of());

        assertThatThrownBy(() -> BacktestEngine.run(s, Map.of("AAA", aaa), d("1000"),
                LocalDate.parse("2030-01-01"), LocalDate.parse("2030-12-31")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 결정일에는_그날까지의_종가_기록만_받는다() {
        List<Bar> aaa = series("2024-01-02", "100", "101", "102", "103");
        List<String> windows = new ArrayList<>();
        Strategy s = Strategy.of("hist", ctx -> {
            windows.add(ctx.history().closes("AAA", 3).stream().map(BigDecimal::toPlainString)
                    .collect(java.util.stream.Collectors.joining(",")));
            return List.of();
        });

        BacktestEngine.run(s, Map.of("AAA", aaa), d("1000"), aaa.get(0).date(), aaa.get(3).date());

        assertThat(windows).containsExactly("100", "100,101", "100,101,102", "101,102,103");
    }

    @Test
    void 워밍업_동안은_전략이_과거로만_보고_시뮬레이션은_그_뒤부터_시작한다() {
        List<Bar> aaa = series("2024-01-02", "100", "101", "102", "103", "104", "105");
        List<String> firstWindow = new ArrayList<>();
        List<LocalDate> decided = new ArrayList<>();
        Strategy s = Strategy.of("warm", ctx -> {
            decided.add(ctx.date());
            if (firstWindow.isEmpty()) {
                ctx.history().closes("AAA", 3).forEach(v -> firstWindow.add(v.toPlainString()));
            }
            return List.of();
        });

        Result r = BacktestEngine.run(s, Map.of("AAA", aaa), d("1000"), aaa.get(0).date(), aaa.get(5).date(),
                new BacktestEngine.Options(2, BigDecimal.ZERO));

        assertThat(decided.get(0)).isEqualTo(aaa.get(2).date());
        assertThat(firstWindow).containsExactly("100", "101", "102");
        assertThat(r.curve()).hasSize(4);
        assertThat(r.curve().get(0).date()).isEqualTo(aaa.get(2).date());
    }

    @Test
    void 시작일이_워밍업이_끝난_날보다_늦으면_시작일부터_돈다() {
        List<Bar> aaa = series("2024-01-02", "100", "101", "102", "103", "104", "105");

        Result r = BacktestEngine.run(Strategy.of("noop", ctx -> List.of()), Map.of("AAA", aaa), d("1000"),
                aaa.get(4).date(), aaa.get(5).date(), new BacktestEngine.Options(2, BigDecimal.ZERO));

        assertThat(r.curve().get(0).date()).isEqualTo(aaa.get(4).date());
    }

    @Test
    void 워밍업이_기록보다_길면_거부한다() {
        List<Bar> aaa = series("2024-01-02", "100", "101", "102");

        assertThatThrownBy(() -> BacktestEngine.run(Strategy.of("noop", ctx -> List.of()), Map.of("AAA", aaa),
                d("1000"), aaa.get(0).date(), aaa.get(2).date(), new BacktestEngine.Options(10, BigDecimal.ZERO)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 워밍업_뒤_첫날도_월과_주의_첫_거래일로_알려_준다() {
        List<Bar> aaa = series("2024-01-02", "100", "100", "100", "100", "100");
        List<String> flags = new ArrayList<>();
        Strategy s = Strategy.of("flags", ctx -> {
            flags.add(flag(ctx));
            return List.of();
        });

        BacktestEngine.run(s, Map.of("AAA", aaa), d("1000"), aaa.get(0).date(), aaa.get(4).date(),
                new BacktestEngine.Options(2, BigDecimal.ZERO));

        assertThat(flags.get(0)).isEqualTo("월O주O");
    }

    @Test
    void 거래_비용은_매수와_매도_금액에_비율로_붙는다() {
        List<Bar> aaa = series("2024-01-02", "100", "100", "100", "100");
        Strategy s = Strategy.of("round-trip", ctx -> {
            if (ctx.date().equals(aaa.get(0).date())) {
                return List.of(buy("AAA", 10));
            }
            return ctx.date().equals(aaa.get(1).date()) ? List.of(sell("AAA", 10)) : List.of();
        });

        Result r = BacktestEngine.run(s, Map.of("AAA", aaa), d("10000"), aaa.get(0).date(), aaa.get(3).date(),
                new BacktestEngine.Options(0, d("0.001")));

        // 둘째 날 매수: 1000 + 비용 1 → 현금 8999, 평가액 9999. 셋째 날 매도: 1000 − 비용 1 → 현금 9998
        assertThat(r.curve().get(1).equityUsd()).isEqualByComparingTo("9999");
        assertThat(r.curve().get(2).equityUsd()).isEqualByComparingTo("9998");
    }

    @Test
    void 비용까지_고려해_살_수_있는_만큼만_산다() {
        List<Bar> aaa = series("2024-01-02", "100", "100", "100");
        Strategy s = Strategy.of("exact", ctx -> ctx.date().equals(aaa.get(0).date()) ? List.of(buy("AAA", 10)) : List.of());

        Result r = BacktestEngine.run(s, Map.of("AAA", aaa), d("1000"), aaa.get(0).date(), aaa.get(2).date(),
                new BacktestEngine.Options(0, d("0.001")));

        // 10주는 1001이 필요해 현금 1000으로는 9주만
        assertThat(r.trades().get(0).qty()).isEqualTo(9);
    }

    @Test
    void 비용_비율이_범위를_벗어나면_거부한다() {
        assertThatThrownBy(() -> new BacktestEngine.Options(0, d("-0.001"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BacktestEngine.Options(-1, BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);
    }

    private static String flag(DayContext ctx) {
        return "월" + (ctx.firstTradingDayOfMonth() ? "O" : "X") + "주" + (ctx.firstTradingDayOfWeek() ? "O" : "X");
    }
}
