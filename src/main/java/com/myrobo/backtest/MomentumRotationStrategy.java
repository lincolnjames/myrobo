package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.DayContext;
import com.myrobo.portfolio.PlanTypes.OrderLine;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 상대 모멘텀 로테이션: 매월 첫 거래일에, 최근 기간(예: 252거래일) 수익률이 안전 자산을 넘는 위험 자산 중
 * 상위 N개(예: 2개)를 같은 비중으로 담는다. 자격이 있는 종목이 N개에 못 미치면 모자란 몫은 안전 자산으로 둔다
 * (절대 모멘텀 필터). 기록이 모자란 종목은 후보에서 빠지고, 안전 자산의 기록이 모자라면 아무것도 하지 않는다.
 */
public final class MomentumRotationStrategy implements Strategy {

    private static final MathContext MC = MathContext.DECIMAL128;

    private final Set<String> universe;
    private final String safeSymbol;
    private final int lookbackDays;
    private final int topN;

    public MomentumRotationStrategy(Set<String> universe, String safeSymbol, int lookbackDays, int topN) {
        this.universe = new TreeSet<>(Objects.requireNonNull(universe, "universe"));
        this.safeSymbol = Objects.requireNonNull(safeSymbol, "safeSymbol");
        if (!universe.contains(safeSymbol)) {
            throw new IllegalArgumentException("종목 목록에 안전 자산이 있어야 함: " + safeSymbol);
        }
        if (lookbackDays < 1 || topN < 1) {
            throw new IllegalArgumentException("기간과 개수는 1 이상이어야 함: " + lookbackDays + ", " + topN);
        }
        this.lookbackDays = lookbackDays;
        this.topN = topN;
    }

    @Override
    public String name() {
        return "모멘텀 로테이션";
    }

    @Override
    public List<OrderLine> decide(DayContext ctx) {
        if (!ctx.firstTradingDayOfMonth()) {
            return List.of();
        }
        Optional<BigDecimal> safeReturn = momentum(ctx, safeSymbol);
        if (safeReturn.isEmpty()) {
            return List.of();
        }
        List<Map.Entry<String, BigDecimal>> eligible = new ArrayList<>();
        for (String symbol : universe) {
            if (symbol.equals(safeSymbol)) {
                continue;
            }
            momentum(ctx, symbol).filter(r -> r.compareTo(safeReturn.get()) > 0)
                    .ifPresent(r -> eligible.add(Map.entry(symbol, r)));
        }
        eligible.sort(Map.Entry.<String, BigDecimal>comparingByValue().reversed()
                .thenComparing(Map.Entry.comparingByKey(Comparator.naturalOrder())));
        List<Map.Entry<String, BigDecimal>> picked = eligible.subList(0, Math.min(topN, eligible.size()));

        BigDecimal slot = BigDecimal.ONE.divide(BigDecimal.valueOf(topN), MC);
        Map<String, BigDecimal> weights = new TreeMap<>();
        universe.forEach(s -> weights.put(s, BigDecimal.ZERO));
        picked.forEach(e -> weights.put(e.getKey(), slot));
        weights.put(safeSymbol, slot.multiply(BigDecimal.valueOf(topN - picked.size())));
        return Rebalancing.toWeights(ctx, weights);
    }

    /** 기간 수익률(오늘 ÷ 기간 전 − 1). 기록이 모자라면 없음. */
    private Optional<BigDecimal> momentum(DayContext ctx, String symbol) {
        List<BigDecimal> closes = ctx.history().closes(symbol, lookbackDays + 1);
        if (closes.size() < lookbackDays + 1) {
            return Optional.empty();
        }
        return Optional.of(closes.get(closes.size() - 1).divide(closes.get(0), MC).subtract(BigDecimal.ONE));
    }
}
