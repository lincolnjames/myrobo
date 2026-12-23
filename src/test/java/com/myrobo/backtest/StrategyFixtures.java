package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.DayContext;
import com.myrobo.backtest.BacktestTypes.History;
import com.myrobo.backtest.BacktestTypes.Portfolio;
import com.myrobo.portfolio.PlanTypes.OrderLine;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.myrobo.backtest.Fixtures.d;

/** 전략 테스트용: 종목별 종가 기록으로 하루치 입력(DayContext)을 만든다. 오늘 가격은 기록의 마지막 값. */
final class StrategyFixtures {

    private static final LocalDate DAY = LocalDate.parse("2024-06-03");

    private StrategyFixtures() {
    }

    static DayContext ctx(Map<String, List<String>> closes, Map<String, Long> held, String cash,
                          boolean monthStart, boolean weekStart) {
        Map<String, List<BigDecimal>> hist = new HashMap<>();
        Map<String, BigDecimal> prices = new HashMap<>();
        closes.forEach((symbol, list) -> {
            List<BigDecimal> values = list.stream().map(Fixtures::d).toList();
            hist.put(symbol, values);
            prices.put(symbol, values.get(values.size() - 1));
        });
        History history = (symbol, count) -> {
            List<BigDecimal> all = hist.getOrDefault(symbol, List.of());
            return all.subList(Math.max(0, all.size() - count), all.size());
        };
        return new DayContext(DAY, prices, new Portfolio(held, d(cash)), monthStart, weekStart, history);
    }

    static List<String> text(List<OrderLine> lines) {
        return lines.stream().map(l -> l.side() + ":" + l.symbol() + ":" + l.qty()).toList();
    }
}
