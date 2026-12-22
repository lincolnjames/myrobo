package com.myrobo.backtest;

import com.myrobo.portfolio.PlanTypes.Side;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 백테스트 입출력 타입 모음. Spring·DB·외부 API에 의존하지 않는다.
 * 금액·가격은 모두 BigDecimal, 주수는 long.
 */
public final class BacktestTypes {

    private BacktestTypes() {
    }

    /**
     * 일봉 하나. 수정종가(adjClose)는 분할·배당을 반영한 값이고, 시가·종가는 그날 실제 값이다.
     */
    public record Bar(LocalDate date, BigDecimal open, BigDecimal close, BigDecimal adjClose) {

        public Bar {
            Objects.requireNonNull(date, "date");
            requirePositive(open, "open");
            requirePositive(close, "close");
            requirePositive(adjClose, "adjClose");
        }

        /** 수정 시가: 수정종가와 같은 기준으로 맞춘 시가 (시가 × 수정종가 ÷ 종가). */
        public BigDecimal adjOpen() {
            return open.multiply(adjClose).divide(close, 6, RoundingMode.HALF_UP);
        }

        private static void requirePositive(BigDecimal v, String name) {
            if (v == null || v.signum() <= 0) {
                throw new IllegalArgumentException(name + "은(는) 0보다 커야 함: " + v);
            }
        }
    }

    /** 보유 주수와 달러 현금. */
    public record Portfolio(Map<String, Long> holdings, BigDecimal cashUsd) {

        public Portfolio {
            holdings = Map.copyOf(holdings);
            Objects.requireNonNull(cashUsd, "cashUsd");
        }
    }

    /**
     * 전략이 하루를 결정할 때 볼 수 있는 모든 것. 그날(date) 종가까지의 정보만 담는다.
     *
     * @param prices 종목별 그날의 수정종가
     */
    public record DayContext(LocalDate date, Map<String, BigDecimal> prices, Portfolio portfolio,
                             boolean firstTradingDayOfMonth, boolean firstTradingDayOfWeek) {

        public DayContext {
            prices = Map.copyOf(prices);
        }
    }

    /** 체결 기록. price는 수정 시가. */
    public record Trade(LocalDate date, Side side, String symbol, long qty, BigDecimal price) {

        public BigDecimal amountUsd() {
            return price.multiply(BigDecimal.valueOf(qty));
        }
    }

    /** 하루 끝(수정종가 기준) 평가액. */
    public record DailyPoint(LocalDate date, BigDecimal equityUsd) {
    }

    /** 한 전략의 백테스트 결과. */
    public record Result(String name, List<DailyPoint> curve, List<Trade> trades, Metrics metrics) {

        public Result {
            curve = List.copyOf(curve);
            trades = List.copyOf(trades);
        }
    }
}
