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

    /** 워밍업(이동평균 200일·모멘텀 252일+1)보다 길어야 시뮬레이션이 돈다. */
    private static final int DAYS = 400;
    private static final int WARMUP = 253;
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
        assertThat(view.results()).extracting(Summary::name).containsExactly("현재 규칙", "단순 보유", "월간 리밸런싱",
                "추세 필터", "모멘텀 로테이션", "현재 규칙 + 추세 필터");
        assertThat(view.results()).allSatisfy(r -> {
            assertThat(r.curve()).hasSize(DAYS - WARMUP);
            assertThat(r.metrics().tradingDays()).isEqualTo(DAYS - WARMUP);
        });
        assertThat(view.warmupDays()).isEqualTo(WARMUP);
        assertThat(view.feeRate()).isEqualByComparingTo("0.001");
        assertThat(view.from()).isEqualTo(firstSimulationDay());
        assertThat(view.initialCashUsd()).isEqualByComparingTo("10000");
    }

    /** 워밍업이 끝난 뒤 첫 거래일: 가짜 일봉의 253번째(0부터) 거래일. */
    private static LocalDate firstSimulationDay() {
        return series("2024-01-02", java.util.Collections.nCopies(DAYS, "1").toArray(String[]::new))
                .get(WARMUP).date();
    }

    @Test
    void 모든_전략이_같은_날_시작하고_앞뒤_구간_지표를_함께_준다() {
        View view = new BacktestService(new FakeHistory(), config).run(null, null, null);

        assertThat(view.results()).allSatisfy(r -> {
            assertThat(r.curve().get(0).date()).isEqualTo(view.from());
            assertThat(r.firstHalf().tradingDays()).isPositive();
            assertThat(r.secondHalf().tradingDays()).isPositive();
            // 앞 구간의 마지막 날이 뒤 구간의 첫날 (경계 하루를 공유)
            assertThat(r.firstHalf().tradingDays() + r.secondHalf().tradingDays()).isEqualTo(DAYS - WARMUP + 1);
        });
    }

    @Test
    void 추세_필터와_모멘텀도_오르는_시장에서는_실제로_투자한다() {
        View view = new BacktestService(new FakeHistory(), config).run(null, null, null);

        assertThat(view.results().subList(3, 6)).allSatisfy(r -> {
            assertThat(r.metrics().tradeCount()).isPositive();
            assertThat(r.metrics().totalReturnPct().signum()).isPositive();
        });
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
        LocalDate from = LocalDate.parse("2025-03-03"); // 워밍업이 끝난 뒤의 날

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
