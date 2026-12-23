package com.myrobo.backtest;

import com.myrobo.portfolio.PlanTypes.PlannerConfig;
import com.myrobo.portfolio.RebalancePlanner;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.myrobo.backtest.Fixtures.d;
import static com.myrobo.backtest.StrategyFixtures.ctx;
import static com.myrobo.backtest.StrategyFixtures.text;
import static org.assertj.core.api.Assertions.assertThat;

/** 현재 규칙(운영 엔진) + 추세 필터: 추세가 꺾이면 VTI 몫이 빠진 목표로 같은 엔진을 돌린다. */
class TrendCoreStrategyTest {

    private static final Set<String> WHITELIST = Set.of("VTI", "SCHR", "GLDM", "BIL");
    private static final Map<String, BigDecimal> ON =
            Map.of("VTI", d("0.35"), "SCHR", d("0.30"), "GLDM", d("0.10"), "BIL", d("0.25"));
    private static final Map<String, BigDecimal> OFF =
            Map.of("SCHR", d("0.30"), "GLDM", d("0.10"), "BIL", d("0.60"));

    private static Strategy strategy() {
        RebalancePlanner planner = new RebalancePlanner(PlannerConfig.defaults());
        return new TrendCoreStrategy(
                new CoreRulesStrategy(planner, ON, WHITELIST, d("25")),
                new CoreRulesStrategy(planner, OFF, WHITELIST, d("25")),
                new TrendRegime("VTI", 3, d("0.03")));
    }

    private static Map<String, List<String>> market(String vti) {
        return Map.of("VTI", List.of("250", "250", vti), "SCHR", List.of("25", "25", "25"),
                "GLDM", List.of("60", "60", "60"), "BIL", List.of("91", "91", "91"));
    }

    @Test
    void buysTheStockPortionWhileTheTrendIsUp() {
        List<String> lines = text(strategy().decide(ctx(market("250"), Map.of(), "10000", true, true)));

        assertThat(lines).anyMatch(l -> l.startsWith("BUY:VTI:"));
    }

    @Test
    void leavesTheStockPortionOutWhenTheTrendIsDown() {
        List<String> lines = text(strategy().decide(ctx(market("200"), Map.of(), "10000", true, true)));

        assertThat(lines).isNotEmpty();
        assertThat(lines).noneMatch(l -> l.contains(":VTI:"));
    }

    @Test
    void sellsTheHeldStockWhenTheTrendTurnsDown() {
        List<String> lines = text(strategy().decide(
                ctx(market("200"), Map.of("VTI", 20L, "BIL", 20L), "0", true, true)));

        assertThat(lines).anyMatch(l -> l.startsWith("SELL:VTI:"));
    }
}
