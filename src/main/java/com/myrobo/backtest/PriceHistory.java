package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.Bar;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 과거 일봉 읽기 전용 창구. 구현은 DB({@link JdbcPriceHistory}), 테스트는 가짜.
 */
public interface PriceHistory {

    /**
     * 종목별 일봉을 날짜 오름차순으로 돌려준다. 기간(양 끝 포함) 안에 없으면 그 종목은 빈 목록.
     */
    Map<String, List<Bar>> load(Set<String> symbols, LocalDate from, LocalDate to);
}
