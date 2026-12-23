package com.myrobo.backtest;

import com.myrobo.portfolio.PlanTypes.OrderLine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static com.myrobo.backtest.Fixtures.d;
import static com.myrobo.backtest.StrategyFixtures.ctx;
import static com.myrobo.backtest.StrategyFixtures.text;
import static org.assertj.core.api.Assertions.assertThat;

/** 추세 필터: 위험 자산(AAA)이 추세 아래면 그 비중을 안전 자산(BBB)으로 옮긴다. 판정은 주 1회, 리밸런싱은 월 1회. */
class TrendFilterStrategyTest {

    private static final Map<String, BigDecimal> WEIGHTS = Map.of("AAA", d("0.6"), "BBB", d("0.4"));

    private static Strategy strategy() {
        return new TrendFilterStrategy(WEIGHTS, "AAA", "BBB", 3, d("0.03"));
    }

    private static final Map<String, List<String>> FLAT = Map.of(
            "AAA", List.of("100", "100", "100"), "BBB", List.of("50", "50", "50"));

    @Test
    void buysTheTargetWeightsWhileTheTrendIsUp() {
        List<OrderLine> lines = strategy().decide(ctx(FLAT, Map.of(), "10000", true, true));

        assertThat(text(lines)).containsExactlyInAnyOrder("BUY:AAA:60", "BUY:BBB:80");
    }

    @Test
    void movesTheRiskWeightToTheSafeAssetWhenTheTrendIsDown() {
        Map<String, List<String>> down = Map.of("AAA", List.of("100", "100", "80"), "BBB", List.of("50", "50", "50"));

        List<OrderLine> lines = strategy().decide(ctx(down, Map.of("AAA", 60L, "BBB", 80L), "0", true, true));

        // 총 8800 (AAA 60주×80 + BBB 80주×50) 전부 BBB로: 176주 목표, 96주 추가
        assertThat(text(lines)).containsExactly("SELL:AAA:60", "BUY:BBB:96");
    }

    @Test
    void doesNotReevaluateOrTradeOutsideWeeklyAndMonthlyDays() {
        Strategy s = strategy();
        s.decide(ctx(FLAT, Map.of(), "10000", true, true));
        Map<String, List<String>> crash = Map.of("AAA", List.of("100", "100", "50"), "BBB", List.of("50", "50", "50"));

        List<OrderLine> lines = s.decide(ctx(crash, Map.of("AAA", 60L, "BBB", 80L), "0", false, false));

        assertThat(lines).isEmpty();
    }

    @Test
    void staysPutInsideTheBufferBand() {
        Strategy s = strategy();
        s.decide(ctx(FLAT, Map.of(), "10000", true, true));
        Map<String, List<String>> dip = Map.of("AAA", List.of("100", "100", "99"), "BBB", List.of("50", "50", "50"));

        List<OrderLine> lines = s.decide(ctx(dip, Map.of("AAA", 60L, "BBB", 80L), "0", false, true));

        assertThat(lines).isEmpty();
    }

    @Test
    void rebalancesBackToTheTargetOnTheFirstTradingDayOfTheMonth() {
        Strategy s = strategy();
        s.decide(ctx(FLAT, Map.of(), "10000", true, true));

        List<OrderLine> lines = s.decide(ctx(FLAT, Map.of("AAA", 80L, "BBB", 40L), "0", true, false));

        assertThat(text(lines)).containsExactly("SELL:AAA:20", "BUY:BBB:40");
    }

    @Test
    void returnsToTheRiskAssetWhenTheTrendRecovers() {
        Strategy s = strategy();
        Map<String, List<String>> down = Map.of("AAA", List.of("100", "100", "80"), "BBB", List.of("50", "50", "50"));
        s.decide(ctx(down, Map.of(), "10000", true, true));
        Map<String, List<String>> up = Map.of("AAA", List.of("80", "80", "100"), "BBB", List.of("50", "50", "50"));

        List<OrderLine> lines = s.decide(ctx(up, Map.of("BBB", 200L), "0", false, true));

        assertThat(text(lines)).containsExactly("SELL:BBB:120", "BUY:AAA:60");
    }
}
