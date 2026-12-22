package com.myrobo.backtest;

import com.myrobo.backtest.BacktestService.Summary;
import com.myrobo.backtest.BacktestService.View;
import com.myrobo.backtest.BacktestTypes.Bar;
import com.myrobo.common.config.LoadedConfig;
import com.myrobo.common.config.RoboConfigFiles;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static com.myrobo.backtest.Fixtures.d;
import static com.myrobo.backtest.Fixtures.series;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BacktestServiceTest {

    private static final int DAYS = 120;
    private static final Map<String, String> BASE = Map.of("VTI", "250", "SCHR", "25", "GLDM", "60", "BIL", "91");

    private static LoadedConfig config;

    @BeforeAll
    static void loadConfig() throws IOException {
        config = RoboConfigFiles.load(Path.of("config/robo-config.yml"));
    }

    /** 종목마다 완만히 오르는 가짜 일봉. 요청받은 종목을 기록한다. */
    private static final class FakeHistory implements PriceHistory {
        final List<Set<String>> requested = new ArrayList<>();

        @Override
        public Map<String, List<Bar>> load(Set<String> symbols, LocalDate from, LocalDate to) {
            requested.add(symbols);
            Map<String, List<Bar>> out = new HashMap<>();
            for (String symbol : symbols) {
                BigDecimal base = d(BASE.get(symbol));
                String[] closes = IntStream.range(0, DAYS)
                        .mapToObj(i -> base.add(base.multiply(d("0.001")).multiply(BigDecimal.valueOf(i))).toPlainString())
                        .toArray(String[]::new);
                out.put(symbol, series("2024-01-02", closes).stream()
                        .filter(b -> !b.date().isBefore(from) && !b.date().isAfter(to)).toList());
            }
            return out;
        }
    }

    @Test
    void 설정의_종목으로_전략_셋을_같은_데이터에_돌려_비교한다() {
        FakeHistory history = new FakeHistory();

        View view = new BacktestService(history, config).run(null, null, null);

        assertThat(history.requested).hasSize(1);
        assertThat(history.requested.get(0)).isEqualTo(config.config().whitelist());
        assertThat(view.results()).extracting(Summary::name).containsExactly("현재 규칙", "단순 보유", "월간 리밸런싱");
        assertThat(view.results()).allSatisfy(r -> {
            assertThat(r.curve()).hasSize(DAYS);
            assertThat(r.metrics().tradingDays()).isEqualTo(DAYS);
        });
        assertThat(view.from()).isEqualTo(LocalDate.parse("2024-01-02"));
        assertThat(view.initialCashUsd()).isEqualByComparingTo("10000");
    }

    @Test
    void 현재_규칙도_실제로_주문을_내서_투자한다() {
        View view = new BacktestService(new FakeHistory(), config).run(null, null, null);

        Summary core = view.results().get(0);

        // 아무 주문도 안 내고 현금만 들고 있으면 평가액이 그대로다. 가격이 오르는 데이터라 투자했다면 불어나 있어야 한다.
        assertThat(core.metrics().tradeCount()).isPositive();
        assertThat(core.metrics().totalReturnPct().signum()).isPositive();
    }

    @Test
    void 비교_기준은_첫날_바로_코어_비중으로_산다() {
        View view = new BacktestService(new FakeHistory(), config).run(null, null, null);

        Summary buyAndHold = view.results().get(1);

        assertThat(buyAndHold.metrics().tradeCount()).isEqualTo(config.config().whitelist().size());
    }

    @Test
    void 시작일을_정하면_그날부터_돈다() {
        LocalDate from = LocalDate.parse("2024-03-01");

        View view = new BacktestService(new FakeHistory(), config).run(from, null, d("5000"));

        assertThat(view.from()).isEqualTo(from);
        assertThat(view.initialCashUsd()).isEqualByComparingTo("5000");
        assertThat(view.results().get(0).curve().get(0).date()).isEqualTo(from);
    }

    @Test
    void 해석에_필요한_한계를_함께_알려_준다() {
        View view = new BacktestService(new FakeHistory(), config).run(null, null, null);

        assertThat(String.join(" ", view.notes())).contains("달러").contains("수수료").contains("원화");
    }

    @Test
    void 시작일이_끝일보다_늦으면_거부한다() {
        BacktestService service = new BacktestService(new FakeHistory(), config);

        assertThatThrownBy(() -> service.run(LocalDate.parse("2024-06-01"), LocalDate.parse("2024-05-01"), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 현금이_범위를_벗어나면_거부한다() {
        BacktestService service = new BacktestService(new FakeHistory(), config);

        assertThatThrownBy(() -> service.run(null, null, d("1")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.run(null, null, d("999999999999")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
