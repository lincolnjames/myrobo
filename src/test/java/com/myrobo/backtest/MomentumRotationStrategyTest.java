package com.myrobo.backtest;

import com.myrobo.portfolio.PlanTypes.OrderLine;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.myrobo.backtest.StrategyFixtures.ctx;
import static com.myrobo.backtest.StrategyFixtures.text;
import static org.assertj.core.api.Assertions.assertThat;

/** 상대 모멘텀: 매월 첫 거래일, 기간 수익률이 안전 자산(SAFE)을 넘는 위험 자산 중 상위 2개를 같은 비중으로. */
class MomentumRotationStrategyTest {

    private static Strategy strategy() {
        return new MomentumRotationStrategy(Set.of("AAA", "BBB", "CCC", "SAFE"), "SAFE", 3, 2);
    }

    /** 3개월 전 100 → 오늘 값. 안전 자산은 +1%. */
    private static Map<String, List<String>> market(String aaa, String bbb, String ccc) {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put("AAA", List.of("100", "105", "110", aaa));
        m.put("BBB", List.of("100", "101", "102", bbb));
        m.put("CCC", List.of("100", "99", "98", ccc));
        m.put("SAFE", List.of("100", "100", "100.5", "101"));
        return m;
    }

    @Test
    void holdsTheTopTwoRiskAssetsAboveTheSafeReturn() {
        // AAA +20%, BBB +10%, CCC −5%, SAFE +1%
        List<OrderLine> lines = strategy().decide(ctx(market("120", "110", "95"), Map.of(), "10000", true, true));

        assertThat(text(lines)).containsExactly("BUY:AAA:41", "BUY:BBB:45");
    }

    @Test
    void fillsTheEmptySlotWithTheSafeAsset() {
        // BBB는 +0.5%로 SAFE(+1%)보다 낮아 제외 → AAA 50% + SAFE 50%
        List<OrderLine> lines = strategy().decide(ctx(market("120", "100.5", "95"), Map.of(), "10000", true, true));

        assertThat(text(lines)).containsExactly("BUY:AAA:41", "BUY:SAFE:49");
    }

    @Test
    void goesAllSafeWhenNothingBeatsTheSafeReturn() {
        List<OrderLine> lines = strategy().decide(ctx(market("100.5", "100.5", "95"), Map.of(), "10000", true, true));

        assertThat(text(lines)).containsExactly("BUY:SAFE:99");
    }

    @Test
    void sellsWhatDroppedOutOfTheTopBeforeBuyingTheNewOnes() {
        List<OrderLine> lines = strategy().decide(
                ctx(market("120", "110", "95"), Map.of("CCC", 100L), "0", true, false));

        assertThat(text(lines)).containsExactly("SELL:CCC:100", "BUY:AAA:39", "BUY:BBB:43");
    }

    @Test
    void doesNothingOutsideTheFirstTradingDayOfTheMonth() {
        assertThat(strategy().decide(ctx(market("120", "110", "95"), Map.of(), "10000", false, true))).isEmpty();
    }

    @Test
    void doesNothingWhileTheHistoryIsTooShort() {
        Map<String, List<String>> short3 = Map.of("AAA", List.of("100", "110", "120"), "BBB", List.of("100", "101", "110"),
                "CCC", List.of("100", "99", "95"), "SAFE", List.of("100", "100", "101"));

        assertThat(strategy().decide(ctx(short3, Map.of(), "10000", true, true))).isEmpty();
    }
}
