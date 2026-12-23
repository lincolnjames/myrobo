package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.DayContext;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.List;
import java.util.Objects;

/**
 * 이동평균 추세 판정 (상태를 가진다: 한 번의 백테스트마다 새로 만든다).
 *
 * <p>처음에는 가격이 이동평균 이상이면 켜짐(위험 자산 보유), 아니면 꺼짐으로 시작한다. 그다음에는
 * <b>이동평균의 ±완충(예: 3%) 밖으로 나가야만</b> 바뀐다: 평균×(1+완충)을 넘으면 켜지고, 평균×(1−완충) 밑으로
 * 내려가면 꺼진다. 그 사이에서는 현재 상태를 유지해 경계 근처에서 자주 뒤집히지 않는다.
 * 기록이 이동평균 일수보다 짧으면 판정하지 않고 현재 상태(처음엔 켜짐)를 유지한다.
 */
public final class TrendRegime {

    private static final MathContext MC = MathContext.DECIMAL128;

    private final String symbol;
    private final int smaDays;
    private final BigDecimal upper;
    private final BigDecimal lower;
    private boolean riskOn = true;
    private boolean initialized;

    public TrendRegime(String symbol, int smaDays, BigDecimal buffer) {
        this.symbol = Objects.requireNonNull(symbol, "symbol");
        if (smaDays < 2) {
            throw new IllegalArgumentException("이동평균 일수는 2 이상이어야 함: " + smaDays);
        }
        if (buffer == null || buffer.signum() < 0 || buffer.compareTo(BigDecimal.ONE) >= 0) {
            throw new IllegalArgumentException("완충 비율은 0 이상 1 미만이어야 함: " + buffer);
        }
        this.smaDays = smaDays;
        this.upper = BigDecimal.ONE.add(buffer);
        this.lower = BigDecimal.ONE.subtract(buffer);
    }

    public boolean riskOn() {
        return riskOn;
    }

    /** 오늘까지의 종가로 다시 판정하고 현재 상태(켜짐=true)를 돌려준다. */
    public boolean evaluate(DayContext ctx) {
        List<BigDecimal> closes = ctx.history().closes(symbol, smaDays);
        if (closes.size() < smaDays) {
            return riskOn;
        }
        BigDecimal sma = closes.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(closes.size()), MC);
        BigDecimal price = closes.get(closes.size() - 1);
        if (!initialized) {
            riskOn = price.compareTo(sma) >= 0;
            initialized = true;
        } else if (price.compareTo(sma.multiply(upper)) > 0) {
            riskOn = true;
        } else if (price.compareTo(sma.multiply(lower)) < 0) {
            riskOn = false;
        }
        return riskOn;
    }
}
