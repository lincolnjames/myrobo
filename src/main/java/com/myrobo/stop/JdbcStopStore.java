package com.myrobo.stop;

import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/** emergency_stop 테이블 저장소. 추가와 조회만 한다. */
public final class JdbcStopStore implements StopStore {

    static final String LATEST = "select active, reason, created_at from emergency_stop order by id desc limit 1";
    static final String RECENT = "select active, reason, created_at from emergency_stop order by id desc limit :n";
    static final String INSERT = "insert into emergency_stop (active, reason, created_at) values (:active, :reason, :at)";

    private final JdbcClient jdbc;

    public JdbcStopStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<StopEvent> latest() {
        return jdbc.sql(LATEST).query(JdbcStopStore::event).optional();
    }

    @Override
    public void append(StopEvent event) {
        jdbc.sql(INSERT)
                .param("active", event.active())
                .param("reason", event.reason())
                .param("at", OffsetDateTime.ofInstant(event.at(), ZoneOffset.UTC))
                .update();
    }

    @Override
    public List<StopEvent> recent(int limit) {
        return jdbc.sql(RECENT).param("n", Math.max(1, limit)).query(JdbcStopStore::event).list();
    }

    private static StopEvent event(ResultSet rs, int row) throws SQLException {
        return new StopEvent(rs.getBoolean("active"), rs.getString("reason"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
