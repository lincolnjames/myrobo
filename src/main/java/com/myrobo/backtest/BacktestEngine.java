package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.Bar;
import com.myrobo.backtest.BacktestTypes.DailyPoint;
import com.myrobo.backtest.BacktestTypes.DayContext;
import com.myrobo.backtest.BacktestTypes.History;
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
 * <p>하루의 순서: ① 전날 결정한 주문을 오늘 수정 시가에 체결(매도 먼저, 매수는 현금이 허락하는 만큼, 거래 비용 포함)
 * ② 수정종가로 평가 ③ 전략이 오늘 종가까지의 정보로 다음 거래일 주문을 결정.
 * 마지막 날의 결정은 체결할 다음 날이 없어 버려진다.
 *
 * <p>모든 종목에 일봉이 있는 날만 거래일로 본다. 전략에는 그날까지의 종가 기록({@link History})만 보여 주므로
 * 미래를 볼 수 없다. <b>워밍업</b>: 기록이 필요한 전략(이동평균·모멘텀)이 모든 전략과 같은 날 시작할 수 있게,
 * 앞의 N거래일은 기록으로만 쓰고 시뮬레이션(체결·평가·결정)은 그 뒤부터 한다.
 * 세금·환전·슬리피지는 반영하지 않는다(달러 기준).
 */
public final class BacktestEngine {

    private static final int EQUITY_SCALE = 4;
    private static final BigDecimal MAX_FEE_RATE = new BigDecimal("0.05");

    /**
     * @param warmupDays 시뮬레이션 시작 전에 기록으로만 쓰는 거래일 수
     * @param feeRate    체결 금액에 붙는 거래 비용 비율 (0.001 = 0.1%), 매수·매도 각각
     */
    public record Options(int warmupDays, BigDecimal feeRate) {

        public Options {
            if (warmupDays < 0) {
                throw new IllegalArgumentException("워밍업 일수는 0 이상이어야 함: " + warmupDays);
            }
            if (feeRate == null || feeRate.signum() < 0 || feeRate.compareTo(MAX_FEE_RATE) >= 0) {
                throw new IllegalArgumentException("거래 비용 비율은 0 이상 " + MAX_FEE_RATE + " 미만이어야 함: " + feeRate);
            }
        }

        /** 워밍업도 비용도 없음. */
        public static Options none() {
            return new Options(0, BigDecimal.ZERO);
        }
    }

    private BacktestEngine() {
    }

    public static Result run(Strategy strategy, Map<String, List<Bar>> bars, BigDecimal initialCashUsd,
                             LocalDate from, LocalDate to) {
        return run(strategy, bars, initialCashUsd, from, to, Options.none());
    }

    /**
     * @param from 시뮬레이션을 시작할 가장 이른 날. 워밍업이 더 늦게 끝나면 그 날부터 시작한다
     * @param to   마지막 날
     */
    public static Result run(Strategy strategy, Map<String, List<Bar>> bars, BigDecimal initialCashUsd,
                             LocalDate from, LocalDate to, Options options) {
        Objects.requireNonNull(strategy, "strategy");
        Objects.requireNonNull(options, "options");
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
        List<LocalDate> timeline = commonDates(bySymbol, to);
        int startIdx = startIndex(timeline, from, options.warmupDays());
        if (startIdx < 0) {
            throw new IllegalArgumentException("기간 " + from + "~" + to + "에 시뮬레이션을 시작할 수 있는 날이 없음 "
                    + "(모든 종목에 일봉이 있는 날 기준, 워밍업 " + options.warmupDays() + "거래일)");
        }
        Map<String, List<BigDecimal>> adjCloses = adjCloses(bySymbol, timeline);

        Map<String, Long> holdings = new HashMap<>();
        BigDecimal cash = initialCashUsd;
        List<OrderLine> pending = List.of();
        List<DailyPoint> curve = new ArrayList<>();
        List<Trade> trades = new ArrayList<>();

        for (int i = startIdx; i < timeline.size(); i++) {
            LocalDate date = timeline.get(i);

            cash = fill(date, pending, bySymbol, holdings, cash, trades, options.feeRate());

            Map<String, BigDecimal> closes = new TreeMap<>();
            BigDecimal equity = cash;
            for (Map.Entry<String, Map<LocalDate, Bar>> e : bySymbol.entrySet()) {
                BigDecimal close = e.getValue().get(date).adjClose();
                closes.put(e.getKey(), close);
                equity = equity.add(close.multiply(BigDecimal.valueOf(holdings.getOrDefault(e.getKey(), 0L))));
            }
            curve.add(new DailyPoint(date, equity.setScale(EQUITY_SCALE, RoundingMode.HALF_UP)));

            // 시뮬레이션 첫날은 월·주의 첫 거래일로 본다 (워밍업 뒤 월 중간에 시작해도 바로 투자할 수 있게)
            LocalDate previous = i == startIdx ? null : timeline.get(i - 1);
            int today = i;
            History history = (symbol, count) -> window(adjCloses.get(symbol), today, count);
            DayContext ctx = new DayContext(date, closes, new Portfolio(holdings, cash),
                    previous == null || !YearMonth.from(previous).equals(YearMonth.from(date)),
                    previous == null || !sameIsoWeek(previous, date), history);
            pending = strategy.decide(ctx);
        }
        return new Result(strategy.name(), curve, trades, Metrics.of(curve, trades));
    }

    /** 매도를 먼저, 그다음 매수. 보유보다 많이 팔거나 현금보다 많이 사지 않는다(비용 포함). 새 현금을 돌려준다. */
    private static BigDecimal fill(LocalDate date, List<OrderLine> orders,
                                   Map<String, Map<LocalDate, Bar>> bySymbol,
                                   Map<String, Long> holdings, BigDecimal cash, List<Trade> trades,
                                   BigDecimal feeRate) {
        BigDecimal remaining = cash;
        BigDecimal buyFactor = BigDecimal.ONE.add(feeRate);
        BigDecimal sellFactor = BigDecimal.ONE.subtract(feeRate);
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
                    long affordable = remaining.divide(price.multiply(buyFactor), 0, RoundingMode.DOWN).longValueExact();
                    qty = Math.min(o.qty(), affordable);
                }
                if (qty <= 0) {
                    continue;
                }
                BigDecimal amount = price.multiply(BigDecimal.valueOf(qty));
                if (side == Side.SELL) {
                    remaining = remaining.add(amount.multiply(sellFactor));
                    holdings.put(o.symbol(), held - qty);
                } else {
                    remaining = remaining.subtract(amount.multiply(buyFactor));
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

    /** 모든 종목에 일봉이 있는 날 (끝일까지). 시작일 앞의 날도 기록용으로 포함한다. */
    private static List<LocalDate> commonDates(Map<String, Map<LocalDate, Bar>> bySymbol, LocalDate to) {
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
            if (!d.isAfter(to)) {
                out.add(d);
            }
        }
        return out;
    }

    /** 시작일 이후 첫 거래일과 워밍업 일수 중 늦은 쪽의 위치. 시작할 수 없으면 −1. */
    private static int startIndex(List<LocalDate> timeline, LocalDate from, int warmupDays) {
        for (int i = 0; i < timeline.size(); i++) {
            if (!timeline.get(i).isBefore(from)) {
                int idx = Math.max(i, warmupDays);
                return idx < timeline.size() ? idx : -1;
            }
        }
        return -1;
    }

    private static Map<String, List<BigDecimal>> adjCloses(Map<String, Map<LocalDate, Bar>> bySymbol,
                                                            List<LocalDate> timeline) {
        Map<String, List<BigDecimal>> out = new HashMap<>();
        bySymbol.forEach((symbol, series) ->
                out.put(symbol, timeline.stream().map(d -> series.get(d).adjClose()).toList()));
        return out;
    }

    /** 오늘(포함)까지의 최근 count개. */
    private static List<BigDecimal> window(List<BigDecimal> all, int today, int count) {
        if (all == null || count <= 0) {
            return List.of();
        }
        int end = today + 1;
        return List.copyOf(all.subList(Math.max(0, end - count), end));
    }

    private static boolean sameIsoWeek(LocalDate a, LocalDate b) {
        WeekFields iso = WeekFields.ISO;
        return a.get(iso.weekBasedYear()) == b.get(iso.weekBasedYear())
                && a.get(iso.weekOfWeekBasedYear()) == b.get(iso.weekOfWeekBasedYear());
    }
}
