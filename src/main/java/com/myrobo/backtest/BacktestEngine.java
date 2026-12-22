package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.Bar;
import com.myrobo.backtest.BacktestTypes.DailyPoint;
import com.myrobo.backtest.BacktestTypes.DayContext;
import com.myrobo.backtest.BacktestTypes.Portfolio;
import com.myrobo.backtest.BacktestTypes.Result;
import com.myrobo.backtest.BacktestTypes.Trade;
import com.myrobo.portfolio.PlanTypes.OrderLine;
import com.myrobo.portfolio.PlanTypes.Side;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 일봉 백테스트 엔진. 순수 계산이라 DB 없이 돈다.
 *
 * <p>하루의 순서: ① 전날 결정한 주문을 오늘 수정 시가에 체결(매도 먼저, 매수는 현금이 허락하는 만큼)
 * ② 수정종가로 평가 ③ 전략이 오늘 종가까지의 정보로 다음 거래일 주문을 결정.
 * 마지막 날의 결정은 체결할 다음 날이 없어 버려진다.
 *
 * <p>모든 종목에 일봉이 있는 날만 거래일로 본다. 수수료·세금·환율은 반영하지 않는다(달러 기준).
 */
public final class BacktestEngine {

    private static final int EQUITY_SCALE = 4;

    private BacktestEngine() {
    }

    public static Result run(Strategy strategy, Map<String, List<Bar>> bars, BigDecimal initialCashUsd,
                             LocalDate from, LocalDate to) {
        Objects.requireNonNull(strategy, "strategy");
        if (bars.isEmpty()) {
            throw new IllegalArgumentException("일봉이 없음");
        }
        if (initialCashUsd == null || initialCashUsd.signum() <= 0) {
            throw new IllegalArgumentException("초기 현금은 0보다 커야 함: " + initialCashUsd);
        }
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("시작일이 끝일보다 늦음: " + from + " > " + to);
        }

        Map<String, Map<LocalDate, Bar>> bySymbol = index(bars);
        List<LocalDate> calendar = commonDates(bySymbol, from, to);
        if (calendar.isEmpty()) {
            throw new IllegalArgumentException("기간 " + from + "~" + to + "에 모든 종목의 일봉이 있는 날이 없음");
        }

        Map<String, Long> holdings = new HashMap<>();
        BigDecimal cash = initialCashUsd;
        List<OrderLine> pending = List.of();
        List<DailyPoint> curve = new ArrayList<>();
        List<Trade> trades = new ArrayList<>();

        for (int i = 0; i < calendar.size(); i++) {
            LocalDate date = calendar.get(i);

            cash = fill(date, pending, bySymbol, holdings, cash, trades);

            Map<String, BigDecimal> closes = new TreeMap<>();
            BigDecimal equity = cash;
            for (Map.Entry<String, Map<LocalDate, Bar>> e : bySymbol.entrySet()) {
                BigDecimal close = e.getValue().get(date).adjClose();
                closes.put(e.getKey(), close);
                equity = equity.add(close.multiply(BigDecimal.valueOf(holdings.getOrDefault(e.getKey(), 0L))));
            }
            curve.add(new DailyPoint(date, equity.setScale(EQUITY_SCALE, RoundingMode.HALF_UP)));

            LocalDate previous = i == 0 ? null : calendar.get(i - 1);
            DayContext ctx = new DayContext(date, closes, new Portfolio(holdings, cash),
                    previous == null || !YearMonth.from(previous).equals(YearMonth.from(date)),
                    previous == null || !sameIsoWeek(previous, date));
            pending = strategy.decide(ctx);
        }
        return new Result(strategy.name(), curve, trades, Metrics.of(curve, trades));
    }

    /** 매도를 먼저, 그다음 매수. 보유보다 많이 팔거나 현금보다 많이 사지 않는다. 새 현금을 돌려준다. */
    private static BigDecimal fill(LocalDate date, List<OrderLine> orders,
                                   Map<String, Map<LocalDate, Bar>> bySymbol,
                                   Map<String, Long> holdings, BigDecimal cash, List<Trade> trades) {
        BigDecimal remaining = cash;
        for (Side side : List.of(Side.SELL, Side.BUY)) {
            for (OrderLine o : orders) {
                if (o.side() != side) {
                    continue;
                }
                Map<LocalDate, Bar> series = bySymbol.get(o.symbol());
                if (series == null) {
                    throw new IllegalArgumentException("일봉이 없는 종목의 주문: " + o.symbol());
                }
                BigDecimal price = series.get(date).adjOpen();
                long held = holdings.getOrDefault(o.symbol(), 0L);
                long qty;
                if (side == Side.SELL) {
                    qty = Math.min(o.qty(), held);
                } else {
                    long affordable = remaining.divide(price, 0, RoundingMode.DOWN).longValueExact();
                    qty = Math.min(o.qty(), affordable);
                }
                if (qty <= 0) {
                    continue;
                }
                BigDecimal amount = price.multiply(BigDecimal.valueOf(qty));
                if (side == Side.SELL) {
                    remaining = remaining.add(amount);
                    holdings.put(o.symbol(), held - qty);
                } else {
                    remaining = remaining.subtract(amount);
                    holdings.put(o.symbol(), held + qty);
                }
                trades.add(new Trade(date, side, o.symbol(), qty, price));
            }
        }
        return remaining;
    }

    private static Map<String, Map<LocalDate, Bar>> index(Map<String, List<Bar>> bars) {
        Map<String, Map<LocalDate, Bar>> out = new TreeMap<>();
        bars.forEach((symbol, list) -> {
            Map<LocalDate, Bar> byDate = new TreeMap<>();
            list.forEach(b -> byDate.put(b.date(), b));
            out.put(symbol, byDate);
        });
        return out;
    }

    private static List<LocalDate> commonDates(Map<String, Map<LocalDate, Bar>> bySymbol, LocalDate from, LocalDate to) {
        TreeSet<LocalDate> common = null;
        for (Map<LocalDate, Bar> series : bySymbol.values()) {
            if (common == null) {
                common = new TreeSet<>(series.keySet());
            } else {
                common.retainAll(series.keySet());
            }
        }
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate d : common) {
            if (!d.isBefore(from) && !d.isAfter(to)) {
                out.add(d);
            }
        }
        return out;
    }

    private static boolean sameIsoWeek(LocalDate a, LocalDate b) {
        WeekFields iso = WeekFields.ISO;
        return a.get(iso.weekBasedYear()) == b.get(iso.weekBasedYear())
                && a.get(iso.weekOfWeekBasedYear()) == b.get(iso.weekOfWeekBasedYear());
    }
}
