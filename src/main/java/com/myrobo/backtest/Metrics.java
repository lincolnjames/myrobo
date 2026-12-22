package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.DailyPoint;
import com.myrobo.backtest.BacktestTypes.Trade;
import com.myrobo.valuation.Drawdown;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 백테스트 성과 지표. 모두 퍼센트(샤프만 비율)이고 소수 4자리.
 *
 * <p>무위험 수익률은 0으로 둔다(샤프). 거래일은 연 252일, 연환산 기간은 달력일 ÷ 365.25로 본다.
 * CAGR만 거듭제곱이 필요해 double을 쓴다. 통계값이고 금액이 아니다.
 *
 * @param turnoverPct 연 회전율: 매수+매도 거래대금 합계 ÷ 평균 평가액 ÷ 기간(년)
 */
public record Metrics(BigDecimal totalReturnPct, BigDecimal cagrPct, BigDecimal maxDrawdownPct,
                      BigDecimal volatilityPct, BigDecimal sharpe, BigDecimal turnoverPct,
                      int tradeCount, int tradingDays) {

    private static final MathContext MC = MathContext.DECIMAL128;
    private static final int SCALE = 4;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TRADING_DAYS_PER_YEAR = BigDecimal.valueOf(252);
    private static final double DAYS_PER_YEAR = 365.25;

    public static Metrics of(List<DailyPoint> curve, List<Trade> trades) {
        int days = curve.size();
        if (days < 2) {
            return new Metrics(zero(), zero(), zero(), zero(), zero(), zero(), trades.size(), days);
        }
        BigDecimal start = curve.get(0).equityUsd();
        BigDecimal end = curve.get(days - 1).equityUsd();
        if (start.signum() <= 0) {
            throw new IllegalArgumentException("시작 평가액은 0보다 커야 함: " + start);
        }

        List<BigDecimal> returns = dailyReturns(curve);
        double years = ChronoUnit.DAYS.between(curve.get(0).date(), curve.get(days - 1).date()) / DAYS_PER_YEAR;

        BigDecimal totalReturn = end.divide(start, MC).subtract(BigDecimal.ONE).multiply(HUNDRED);
        BigDecimal mean = mean(returns);
        BigDecimal std = sampleStd(returns, mean);
        BigDecimal annualFactor = TRADING_DAYS_PER_YEAR.sqrt(MC);
        BigDecimal volatility = std.multiply(annualFactor).multiply(HUNDRED);
        BigDecimal sharpe = std.signum() == 0 ? BigDecimal.ZERO : mean.divide(std, MC).multiply(annualFactor);

        return new Metrics(round(totalReturn), round(cagr(start, end, years)), maxDrawdown(curve, returns),
                round(volatility), round(sharpe), round(turnover(curve, trades, years)),
                trades.size(), days);
    }

    private static List<BigDecimal> dailyReturns(List<DailyPoint> curve) {
        List<BigDecimal> out = new ArrayList<>();
        for (int i = 1; i < curve.size(); i++) {
            out.add(curve.get(i).equityUsd().divide(curve.get(i - 1).equityUsd(), MC).subtract(BigDecimal.ONE));
        }
        return out;
    }

    /** 기존 낙폭 계산({@link Drawdown})을 그대로 쓴다. 경보 단계는 필요 없어 빈 목록을 넘긴다. */
    private static BigDecimal maxDrawdown(List<DailyPoint> curve, List<BigDecimal> returns) {
        Drawdown.Row row = Drawdown.next(null, curve.get(0).date(), curve.get(0).equityUsd(), BigDecimal.ZERO, List.of());
        BigDecimal max = row.drawdownPct();
        for (int i = 1; i < curve.size(); i++) {
            row = Drawdown.next(row, curve.get(i).date(), curve.get(i).equityUsd(), returns.get(i - 1), List.of());
            max = max.max(row.drawdownPct());
        }
        return round(max);
    }

    private static BigDecimal cagr(BigDecimal start, BigDecimal end, double years) {
        if (years <= 0) {
            return BigDecimal.ZERO;
        }
        double ratio = end.divide(start, MC).doubleValue();
        return BigDecimal.valueOf((Math.pow(ratio, 1.0 / years) - 1.0) * 100.0);
    }

    private static BigDecimal turnover(List<DailyPoint> curve, List<Trade> trades, double years) {
        if (years <= 0 || trades.isEmpty()) {
            return BigDecimal.ZERO;
        }
        BigDecimal traded = trades.stream().map(Trade::amountUsd).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal avgEquity = mean(curve.stream().map(DailyPoint::equityUsd).toList());
        return traded.divide(avgEquity, MC).divide(BigDecimal.valueOf(years), MC).multiply(HUNDRED);
    }

    private static BigDecimal mean(List<BigDecimal> values) {
        BigDecimal sum = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return sum.divide(BigDecimal.valueOf(values.size()), MC);
    }

    private static BigDecimal sampleStd(List<BigDecimal> values, BigDecimal mean) {
        if (values.size() < 2) {
            return BigDecimal.ZERO;
        }
        BigDecimal squares = BigDecimal.ZERO;
        for (BigDecimal v : values) {
            BigDecimal diff = v.subtract(mean);
            squares = squares.add(diff.multiply(diff));
        }
        return squares.divide(BigDecimal.valueOf(values.size() - 1L), MC).sqrt(MC);
    }

    private static BigDecimal round(BigDecimal v) {
        return v.setScale(SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(SCALE);
    }
}
