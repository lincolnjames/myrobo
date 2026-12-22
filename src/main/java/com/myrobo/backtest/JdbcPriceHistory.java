package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.Bar;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** price_daily에서 일봉을 읽는다 (읽기 전용). 시가가 비어 있으면 종가로 대신한다. */
@Repository
public class JdbcPriceHistory implements PriceHistory {

    static final String SELECT = """
            select symbol, date, open, close, adj_close from price_daily
            where symbol in (:symbols) and date >= :from and date <= :to
            order by symbol, date""";

    private final JdbcClient jdbc;

    public JdbcPriceHistory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<String, List<Bar>> load(Set<String> symbols, LocalDate from, LocalDate to) {
        Map<String, List<Bar>> out = new TreeMap<>();
        symbols.forEach(s -> out.put(s, new ArrayList<>()));
        jdbc.sql(SELECT)
                .param("symbols", symbols)
                .param("from", from)
                .param("to", to)
                .query((rs, n) -> new Row(rs.getString("symbol"), bar(rs)))
                .list()
                .forEach(r -> out.get(r.symbol()).add(r.bar()));
        return out;
    }

    private static Bar bar(ResultSet rs) throws SQLException {
        BigDecimal close = rs.getBigDecimal("close");
        BigDecimal open = rs.getBigDecimal("open");
        return new Bar(rs.getObject("date", LocalDate.class), open == null ? close : open, close,
                rs.getBigDecimal("adj_close"));
    }

    private record Row(String symbol, Bar bar) {
    }
}
