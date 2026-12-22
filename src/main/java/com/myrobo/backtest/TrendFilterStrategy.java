package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.DayContext;
import com.myrobo.portfolio.PlanTypes.OrderLine;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 추세 필터 전략: 목표 비중으로 투자하되, 위험 자산(예: VTI)이 이동평균 추세 아래로 꺾이면 그 비중을 통째로 안전
 * 자산(예: BIL)으로 옮긴다.
 *
 * <ul>
 *   <li>추세 판정은 <b>주의 첫 거래일</b>에만 한다 ({@link TrendRegime}: 평균 ±완충 밖으로 나가야 바뀜)</li>
 *   <li>상태가 바뀌었거나 <b>월의 첫 거래일</b>이면 그 상태의 목표 비중으로 되돌린다</li>
 * </ul>
 * 상태를 가진다: 한 번의 백테스트마다 새 인스턴스를 쓴다.
 */
public final class TrendFilterStrategy implements Strategy {

    private final Map<String, BigDecimal> onWeights;
    private final Map<String, BigDecimal> offWeights;
    private final TrendRegime regime;
    private Boolean applied;

    public TrendFilterStrategy(Map<String, BigDecimal> weights, String riskSymbol, String safeSymbol, int smaDays,
                               BigDecimal buffer) {
        Objects.requireNonNull(weights, "weights");
        if (!weights.containsKey(riskSymbol) || !weights.containsKey(safeSymbol)) {
            throw new IllegalArgumentException("비중에 위험·안전 자산이 모두 있어야 함: " + riskSymbol + ", " + safeSymbol);
        }
        this.onWeights = new TreeMap<>(weights);
        Map<String, BigDecimal> off = new TreeMap<>(weights);
        off.put(safeSymbol, weights.get(safeSymbol).add(weights.get(riskSymbol)));
        off.put(riskSymbol, BigDecimal.ZERO);
        this.offWeights = off;
        this.regime = new TrendRegime(riskSymbol, smaDays, buffer);
    }

    @Override
    public String name() {
        return "추세 필터";
    }

    @Override
    public List<OrderLine> decide(DayContext ctx) {
        if (applied == null || ctx.firstTradingDayOfWeek()) {
            regime.evaluate(ctx);
        }
        boolean on = regime.riskOn();
        boolean due = applied == null || applied != on || ctx.firstTradingDayOfMonth();
        if (!due) {
            return List.of();
        }
        applied = on;
        return Rebalancing.toWeights(ctx, on ? onWeights : offWeights);
    }
}
