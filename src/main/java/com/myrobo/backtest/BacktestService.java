package com.myrobo.backtest;

import com.myrobo.backtest.BacktestTypes.Bar;
import com.myrobo.backtest.BacktestTypes.DailyPoint;
import com.myrobo.backtest.BacktestTypes.Result;
import com.myrobo.common.config.LoadedConfig;
import com.myrobo.common.config.RoboConfig;
import com.myrobo.portfolio.RebalancePlanner;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 설정(robo-config.yml)의 종목·비중·규칙으로 전략 셋을 같은 일봉에 돌려 비교한다. 읽기 전용: DB에 아무것도 쓰지 않는다.
 *
 * <p>비교 대상: 현재 규칙(운영 엔진 그대로), 단순 보유, 월간 리밸런싱. 비교 기준 둘은 위성 몫을 뺀 코어 비중으로
 * 첫날 바로 투자한다(위성은 모의 운용 중이라 코어 비중대로 나눠 담는 것과 같다).
 */
@Service
public class BacktestService {

    private static final LocalDate EARLIEST = LocalDate.of(1990, 1, 1);
    private static final BigDecimal DEFAULT_CASH_USD = new BigDecimal("10000");
    private static final BigDecimal MIN_CASH_USD = new BigDecimal("100");
    private static final BigDecimal MAX_CASH_USD = new BigDecimal("100000000");
    private static final MathContext MC = MathContext.DECIMAL128;

    /** 전략 하나의 요약. 곡선은 하루 끝 평가액(달러). */
    public record Summary(String name, Metrics metrics, List<DailyPoint> curve) {
    }

    /**
     * @param from  실제로 쓴 첫 거래일 (모든 종목에 일봉이 있는 첫날)
     * @param to    실제로 쓴 마지막 거래일
     * @param notes 결과를 해석할 때 알아야 할 한계
     */
    public record View(LocalDate from, LocalDate to, BigDecimal initialCashUsd, String horizon,
                       List<String> symbols, List<Summary> results, List<String> notes) {
    }

    private final PriceHistory history;
    private final LoadedConfig loaded;

    public BacktestService(PriceHistory history, LoadedConfig loaded) {
        this.history = history;
        this.loaded = loaded;
    }

    /**
     * @param from 시작일. null이면 데이터가 있는 첫날부터
     * @param to   끝일. null이면 오늘까지
     * @param initialCashUsd 처음 현금(달러). null이면 1만 달러
     */
    public View run(LocalDate from, LocalDate to, BigDecimal initialCashUsd) {
        LocalDate start = from == null ? EARLIEST : from;
        LocalDate end = to == null ? LocalDate.now() : to;
        if (start.isAfter(end)) {
            throw new IllegalArgumentException("시작일이 끝일보다 늦음: " + start + " > " + end);
        }
        BigDecimal cash = initialCashUsd == null ? DEFAULT_CASH_USD : initialCashUsd;
        if (cash.compareTo(MIN_CASH_USD) < 0 || cash.compareTo(MAX_CASH_USD) > 0) {
            throw new IllegalArgumentException("처음 현금은 " + MIN_CASH_USD + "~" + MAX_CASH_USD + " 달러여야 함: " + cash);
        }

        RoboConfig c = loaded.config();
        Set<String> symbols = c.whitelist();
        Map<String, List<Bar>> bars = history.load(symbols, start, end);
        Map<String, BigDecimal> targets = c.targetsFor(c.goal().horizon());
        Map<String, BigDecimal> coreWeights = coreWeights(targets);

        List<Strategy> strategies = List.of(
                new CoreRulesStrategy(new RebalancePlanner(c.rebalance().toPlannerConfig()), targets, symbols,
                        c.rebalance().maxPlanPct()),
                FixedWeightStrategy.buyAndHold(coreWeights),
                FixedWeightStrategy.monthlyRebalance(coreWeights));

        List<Summary> results = strategies.stream()
                .map(s -> summarize(BacktestEngine.run(s, bars, cash, start, end)))
                .toList();
        List<DailyPoint> curve = results.get(0).curve();
        return new View(curve.get(0).date(), curve.get(curve.size() - 1).date(), cash, c.goal().horizon(),
                symbols.stream().sorted().toList(), results, notes(curve.get(0).date()));
    }

    private static Summary summarize(Result r) {
        return new Summary(r.name(), r.metrics(), r.curve());
    }

    /** 위성 몫을 빼고 코어 종목끼리 합이 1이 되게 다시 나눈다. */
    static Map<String, BigDecimal> coreWeights(Map<String, BigDecimal> targets) {
        BigDecimal core = targets.entrySet().stream()
                .filter(e -> !RebalancePlanner.SATELLITE.equals(e.getKey()))
                .map(Map.Entry::getValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, BigDecimal> out = new TreeMap<>();
        targets.forEach((symbol, w) -> {
            if (!RebalancePlanner.SATELLITE.equals(symbol)) {
                out.put(symbol, w.divide(core, MC));
            }
        });
        return out;
    }

    private static List<String> notes(LocalDate firstDay) {
        return List.of(
                "모든 값은 달러 기준이다. 설정의 최대 낙폭 한도(25%)는 원화 기준이라 환율 변동이 빠져 있다.",
                "수수료·세금·환전 비용과 슬리피지는 반영하지 않았다. 체결은 결정 다음 거래일의 수정 시가로 가정한다.",
                "기간은 모든 종목에 일봉이 있는 구간(" + firstDay + " 이후)이다. 가장 늦게 상장한 종목이 시작일을 정한다.",
                "현재 규칙은 처음 구축할 때 주문안 상한(총자산의 25%)에 맞춰 매주 나눠 투자하므로, 첫날 바로 투자하는 비교 기준보다 늦게 시작한다.",
                "과거 성과는 미래를 보장하지 않는다. 일봉으로는 장중 급락을 재현할 수 없다.");
    }
}
