package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.DayContext;
import com.myrobo.portfolio.PlanTypes.OrderLine;

import java.util.List;
import java.util.Objects;

/**
 * 현재 규칙 + 추세 필터: 운영과 같은 엔진({@link CoreRulesStrategy})을 쓰되, 위험 자산(VTI)이 추세 아래로 꺾이면
 * 그 몫을 안전 자산으로 옮긴 목표로 같은 엔진을 돌린다. 추세 판정은 주의 첫 거래일에 한다.
 * 상태를 가진다: 한 번의 백테스트마다 새 인스턴스를 쓴다.
 */
public final class TrendCoreStrategy implements Strategy {

    private final CoreRulesStrategy riskOn;
    private final CoreRulesStrategy riskOff;
    private final TrendRegime regime;
    private boolean started;

    public TrendCoreStrategy(CoreRulesStrategy riskOn, CoreRulesStrategy riskOff, TrendRegime regime) {
        this.riskOn = Objects.requireNonNull(riskOn, "riskOn");
        this.riskOff = Objects.requireNonNull(riskOff, "riskOff");
        this.regime = Objects.requireNonNull(regime, "regime");
    }

    @Override
    public String name() {
        return "현재 규칙 + 추세 필터";
    }

    @Override
    public List<OrderLine> decide(DayContext ctx) {
        if (!started || ctx.firstTradingDayOfWeek()) {
            regime.evaluate(ctx);
            started = true;
        }
        return (regime.riskOn() ? riskOn : riskOff).decide(ctx);
    }
}
