/**
 * 운영 엔진을 그대로 재사용하는 일봉 백테스트. 엔진·전략·지표는 Spring에 의존하지 않는 순수 코드이고,
 * {@link com.myrobo.backtest.BacktestService}와 {@link com.myrobo.backtest.JdbcPriceHistory}만 조립 역할이다.
 * 스트레스 테스트(과거 구간 재생·충격 시나리오)는 아직 없다.
 */
package com.myrobo.backtest;
