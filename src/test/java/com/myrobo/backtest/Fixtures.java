package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.Bar;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 백테스트 테스트용 데이터 만들기. */
final class Fixtures {

    private Fixtures() {
    }

    static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    static Bar bar(String date, String open, String close) {
        return new Bar(LocalDate.parse(date), d(open), d(close), d(close));
    }

    /** 시작일부터 평일마다 하루씩. 시가 = 종가 = 수정종가. */
    static List<Bar> series(String start, String... closes) {
        List<Bar> out = new ArrayList<>();
        LocalDate day = LocalDate.parse(start);
        for (String close : closes) {
            while (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
                day = day.plusDays(1);
            }
            out.add(new Bar(day, d(close), d(close), d(close)));
            day = day.plusDays(1);
        }
        return out;
    }
}
