package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.DayContext;
import com.myrobo.portfolio.PlanTypes.OrderLine;
import com.myrobo.portfolio.PlanTypes.Side;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 목표 비중으로 되돌리는 주문 계산. 고정 비중 전략과 추세·모멘텀 전략이 같이 쓴다.
 *
 * <p>총액 = 현금 + 비중에 나온 종목의 평가액. 비중이 0인 종목은 전량 매도 대상이고, 비중에 없는 종목은 건드리지
 * 않는다. 주수는 내림이라 남는 돈은 현금으로 둔다. 매도가 앞에 오도록 정렬해 돌려준다.
 */
final class Rebalancing {

    private Rebalancing() {
    }

    static List<OrderLine> toWeights(DayContext ctx, Map<String, BigDecimal> weights) {
        Map<String, Long> held = ctx.portfolio().holdings();
        BigDecimal total = ctx.portfolio().cashUsd();
        for (String symbol : weights.keySet()) {
            total = total.add(price(ctx, symbol).multiply(BigDecimal.valueOf(held.getOrDefault(symbol, 0L))));
        }

        List<OrderLine> sells = new ArrayList<>();
        List<OrderLine> buys = new ArrayList<>();
        for (Map.Entry<String, BigDecimal> e : weights.entrySet()) {
            BigDecimal price = price(ctx, e.getKey());
            long target = total.multiply(e.getValue()).divide(price, 0, RoundingMode.DOWN).longValueExact();
            long diff = target - held.getOrDefault(e.getKey(), 0L);
            if (diff < 0) {
                sells.add(new OrderLine(Side.SELL, e.getKey(), -diff, price.multiply(BigDecimal.valueOf(-diff))));
            } else if (diff > 0) {
                buys.add(new OrderLine(Side.BUY, e.getKey(), diff, price.multiply(BigDecimal.valueOf(diff))));
            }
        }
        sells.addAll(buys);
        return sells;
    }

    private static BigDecimal price(DayContext ctx, String symbol) {
        BigDecimal p = ctx.prices().get(symbol);
        if (p == null) {
            throw new IllegalArgumentException("가격이 없는 종목: " + symbol);
        }
        return p;
    }
}
