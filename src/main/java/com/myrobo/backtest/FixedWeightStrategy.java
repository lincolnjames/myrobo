package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.DayContext;
import com.myrobo.portfolio.PlanTypes.OrderLine;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 고정 비중 전략: 비교 기준(벤치마크)용. 현재 규칙이 이보다 나은지 본다.
 *
 * <ul>
 *   <li>{@link #buyAndHold}: 처음에 목표 비중으로 사고 그대로 둔다</li>
 *   <li>{@link #monthlyRebalance}: 매월 첫 거래일에 목표 비중으로 되돌린다</li>
 * </ul>
 * 비중에 없는 종목은 건드리지 않는다. 주수는 내림이라 남는 돈은 현금으로 둔다.
 */
public final class FixedWeightStrategy implements Strategy {

    private static final BigDecimal SUM_TOLERANCE = new BigDecimal("0.0001");

    private final String name;
    private final Map<String, BigDecimal> weights;
    private final boolean monthly;

    private FixedWeightStrategy(String name, Map<String, BigDecimal> weights, boolean monthly) {
        BigDecimal sum = weights.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (weights.isEmpty() || sum.subtract(BigDecimal.ONE).abs().compareTo(SUM_TOLERANCE) > 0
                || weights.values().stream().anyMatch(w -> w.signum() < 0)) {
            throw new IllegalArgumentException("비중은 0 이상이고 합계가 1이어야 함: " + weights);
        }
        this.name = name;
        this.weights = new TreeMap<>(weights);
        this.monthly = monthly;
    }

    public static Strategy buyAndHold(Map<String, BigDecimal> weights) {
        return new FixedWeightStrategy("단순 보유", weights, false);
    }

    public static Strategy monthlyRebalance(Map<String, BigDecimal> weights) {
        return new FixedWeightStrategy("월간 리밸런싱", weights, true);
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public List<OrderLine> decide(DayContext ctx) {
        Map<String, Long> held = ctx.portfolio().holdings();
        if (monthly ? !ctx.firstTradingDayOfMonth() : weights.keySet().stream().anyMatch(s -> held.getOrDefault(s, 0L) > 0)) {
            return List.of();
        }
        return Rebalancing.toWeights(ctx, weights);
    }
}
