package com.myrobo.backtest;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.myrobo.backtest.Fixtures.d;
import static com.myrobo.backtest.StrategyFixtures.ctx;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 이동평균 추세 판정: 평균 ±완충(3%) 밖으로 나가야만 상태가 바뀐다. */
class TrendRegimeTest {

    private static boolean eval(TrendRegime r, String... closes) {
        return r.evaluate(ctx(Map.of("AAA", List.of(closes)), Map.of(), "0", false, false));
    }

    @Test
    void startsRiskOnWhenThePriceIsAtOrAboveTheAverage() {
        TrendRegime r = new TrendRegime("AAA", 5, d("0.03"));

        assertTrue(eval(r, "100", "100", "100", "100", "100"));
    }

    @Test
    void startsRiskOffWhenThePriceIsBelowTheAverage() {
        TrendRegime r = new TrendRegime("AAA", 5, d("0.03"));

        assertFalse(eval(r, "100", "100", "100", "100", "90"));
    }

    @Test
    void onlyFlipsOutsideTheBufferBand() {
        TrendRegime r = new TrendRegime("AAA", 5, d("0.03"));

        assertFalse(eval(r, "100", "100", "100", "100", "90"));   // 평균 98보다 낮아 꺼짐으로 시작
        assertFalse(eval(r, "100", "100", "100", "90", "101"));   // 평균 98.2, 위쪽 완충 101.15 → 아직 꺼짐
        assertTrue(eval(r, "100", "100", "90", "101", "106"));    // 평균 99.4, 위쪽 완충 102.4 → 켜짐
        assertTrue(eval(r, "100", "90", "101", "106", "99"));     // 평균 99.2, 아래쪽 완충 96.2 → 유지
        assertFalse(eval(r, "90", "101", "106", "99", "90"));     // 평균 97.2, 아래쪽 완충 94.3 → 꺼짐
    }

    @Test
    void keepsTheCurrentStateWhileTheHistoryIsTooShort() {
        TrendRegime r = new TrendRegime("AAA", 5, d("0.03"));

        assertTrue(eval(r, "100", "100", "100"));
        assertTrue(r.riskOn());
    }
}
