package com.myrobo.backtest;

import com.myrobo.backtest.BacktestEngine.Options;
import com.myrobo.backtest.BacktestTypes.Bar;
import com.myrobo.backtest.BacktestTypes.DailyPoint;
import com.myrobo.backtest.BacktestTypes.Result;
import com.myrobo.backtest.BacktestTypes.Trade;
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
 * 설정(robo-config.yml)의 종목·비중·규칙으로 전략들을 같은 일봉·같은 시작일·같은 거래 비용에서 돌려 비교한다.
 * 읽기 전용: DB에 아무것도 쓰지 않는다.
 *
 * <p>비교 대상: 현재 규칙(운영 엔진 그대로), 단순 보유, 월간 리밸런싱, 추세 필터, 모멘텀 로테이션,
 * 현재 규칙 + 추세 필터. 비교 기준 둘과 추세 필터는 위성 몫을 뺀 코어 비중으로 투자한다(위성은 모의 운용 중이라
 * 코어 비중대로 나눠 담는 것과 같다). 추세 필터의 이동평균 일수·완충은 설정의 {@code satellite.trendFilter}를 그대로
 * 쓰고, 모멘텀의 기간·개수는 설정에 없는 실험 값으로 고정해 둔다. <b>파라미터는 결과를 보고 바꾸지 않는다.</b>
 * 결과는 기간을 앞·뒤 절반으로 나눈 지표도 함께 준다(한 구간에서만 이기는 우연을 걸러내려고).
 */
@Service
public class BacktestService {

    private static final LocalDate EARLIEST = LocalDate.of(1990, 1, 1);
    private static final BigDecimal DEFAULT_CASH_USD = new BigDecimal("10000");
    private static final BigDecimal MIN_CASH_USD = new BigDecimal("100");
    private static final BigDecimal MAX_CASH_USD = new BigDecimal("100000000");
    private static final MathContext MC = MathContext.DECIMAL128;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** 설정에 없는 실험 파라미터. 미리 정한 값이고 최적화하지 않는다. */
    static final int MOMENTUM_LOOKBACK_DAYS = 252;
    static final int MOMENTUM_TOP_N = 2;
    /** 매수·매도 금액에 붙는 거래 비용 비율 (수수료 대용). */
    static final BigDecimal FEE_RATE = new BigDecimal("0.001");
    /** 시작일을 직접 줄 때 워밍업 기록을 위해 그 앞으로 더 읽는 해 수. */
    private static final long LOAD_BACK_YEARS = 2;

    /** 추세 필터 설정값 (satellite.trendFilter). */
    record TrendParams(int smaDays, BigDecimal buffer) {
    }

    /**
     * 전략 하나의 요약.
     *
     * @param firstHalf  기간의 앞 절반만 따로 계산한 지표
     * @param secondHalf 기간의 뒤 절반만 따로 계산한 지표
     * @param curve      하루 끝 평가액(달러)
     */
    public record Summary(String name, Metrics metrics, Metrics firstHalf, Metrics secondHalf,
                          List<DailyPoint> curve) {
    }

    /**
     * @param from       실제로 쓴 첫 거래일 (모든 전략이 같은 날 시작)
     * @param to         실제로 쓴 마지막 거래일
     * @param warmupDays 기록으로만 쓴 앞쪽 거래일 수
     * @param feeRate    매수·매도 금액에 붙인 거래 비용 비율
     * @param notes      결과를 해석할 때 알아야 할 한계
     */
    public record View(LocalDate from, LocalDate to, BigDecimal initialCashUsd, String horizon,
                       List<String> symbols, int warmupDays, BigDecimal feeRate, List<Summary> results,
                       List<String> notes) {
    }

    private final PriceHistory history;
    private final LoadedConfig loaded;

    public BacktestService(PriceHistory history, LoadedConfig loaded) {
        this.history = history;
        this.loaded = loaded;
    }

    /**
     * @param from 시작일. null이면 데이터가 있는 첫날부터 (워밍업이 끝난 날 시작)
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
        TrendParams trend = trendParams(c);
        int warmup = Math.max(trend.smaDays(), MOMENTUM_LOOKBACK_DAYS + 1);
        LocalDate loadFrom = from == null ? EARLIEST : from.minusYears(LOAD_BACK_YEARS);
        Map<String, List<Bar>> bars = history.load(symbols, loadFrom, end);

        Map<String, BigDecimal> targets = c.targetsFor(c.goal().horizon());
        Map<String, BigDecimal> coreWeights = coreWeights(targets);
        String risk = instrument(c, "US_STOCK");
        String safe = instrument(c, "T_BILL");
        RebalancePlanner planner = new RebalancePlanner(c.rebalance().toPlannerConfig());
        BigDecimal maxPlanPct = c.rebalance().maxPlanPct();

        // 상태를 가진 전략이 있어서 실행마다 새로 만든다
        List<Strategy> strategies = List.of(
                new CoreRulesStrategy(planner, targets, symbols, maxPlanPct),
                FixedWeightStrategy.buyAndHold(coreWeights),
                FixedWeightStrategy.monthlyRebalance(coreWeights),
                new TrendFilterStrategy(coreWeights, risk, safe, trend.smaDays(), trend.buffer()),
                new MomentumRotationStrategy(symbols, safe, MOMENTUM_LOOKBACK_DAYS, MOMENTUM_TOP_N),
                new TrendCoreStrategy(
                        new CoreRulesStrategy(planner, targets, symbols, maxPlanPct),
                        new CoreRulesStrategy(planner, shiftToSafe(targets, risk, safe), symbols, maxPlanPct),
                        new TrendRegime(risk, trend.smaDays(), trend.buffer())));

        Options options = new Options(warmup, FEE_RATE);
        List<Summary> results = strategies.stream()
                .map(s -> summarize(BacktestEngine.run(s, bars, cash, start, end, options)))
                .toList();
        List<DailyPoint> curve = results.get(0).curve();
        return new View(curve.get(0).date(), curve.get(curve.size() - 1).date(), cash, c.goal().horizon(),
                symbols.stream().sorted().toList(), warmup, FEE_RATE, results, notes(curve.get(0).date(), warmup));
    }

    private static Summary summarize(Result r) {
        List<DailyPoint> curve = r.curve();
        int mid = curve.size() / 2;
        List<DailyPoint> first = curve.subList(0, mid + 1);
        List<DailyPoint> second = curve.subList(mid, curve.size());
        return new Summary(r.name(), r.metrics(), halfMetrics(first, r.trades()), halfMetrics(second, r.trades()),
                curve);
    }

    private static Metrics halfMetrics(List<DailyPoint> part, List<Trade> trades) {
        LocalDate from = part.get(0).date();
        LocalDate to = part.get(part.size() - 1).date();
        List<Trade> inside = trades.stream().filter(t -> !t.date().isBefore(from) && !t.date().isAfter(to)).toList();
        return Metrics.of(part, inside);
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

    /** 위험 자산의 비중을 없애고 그만큼을 안전 자산에 더한다 (위성 몫 등 다른 키는 그대로). */
    static Map<String, BigDecimal> shiftToSafe(Map<String, BigDecimal> targets, String risk, String safe) {
        Map<String, BigDecimal> out = new TreeMap<>(targets);
        BigDecimal moved = out.remove(risk);
        if (moved != null) {
            out.merge(safe, moved, BigDecimal::add);
        }
        return out;
    }

    private static String instrument(RoboConfig c, String assetClass) {
        String symbol = c.instruments().get(assetClass);
        if (symbol == null) {
            throw new IllegalStateException("robo-config.yml의 instruments에 " + assetClass + "가 없음");
        }
        return symbol;
    }

    /** 설정의 satellite.trendFilter(smaDays, bufferPct)를 읽는다. 퍼센트를 비율로 바꾼다. */
    static TrendParams trendParams(RoboConfig c) {
        try {
            Map<?, ?> satellite = (Map<?, ?>) c.raw().get("satellite");
            Map<?, ?> trend = (Map<?, ?>) satellite.get("trendFilter");
            int sma = ((Number) trend.get("smaDays")).intValue();
            BigDecimal buffer = new BigDecimal(trend.get("bufferPct").toString()).divide(HUNDRED, MC);
            return new TrendParams(sma, buffer);
        } catch (RuntimeException e) {
            throw new IllegalStateException("robo-config.yml의 satellite.trendFilter(smaDays, bufferPct)를 읽을 수 없음", e);
        }
    }

    private static List<String> notes(LocalDate firstDay, int warmup) {
        return List.of(
                "모든 값은 달러 기준이다. 설정의 최대 낙폭 한도(25%)는 원화 기준이라 환율 변동이 빠져 있다.",
                "거래 비용은 매수·매도 금액의 " + FEE_RATE.multiply(HUNDRED).stripTrailingZeros().toPlainString()
                        + "%만 반영했다(수수료 대용). 세금·환전 비용·슬리피지는 반영하지 않았다. 체결은 결정 다음 거래일의 수정 시가로 가정한다.",
                "기록이 필요한 전략(이동평균·모멘텀)이 있어, 모든 전략이 첫 거래일로부터 " + warmup + "거래일 뒤인 "
                        + firstDay + "부터 같은 조건으로 시작한다.",
                "현재 규칙은 처음 구축할 때 주문안 상한(총자산의 25%)에 맞춰 매주 나눠 투자하므로, 첫날 바로 투자하는 전략보다 늦게 시작한다.",
                "firstHalf·secondHalf는 기간을 절반으로 나눠 각각 계산한 지표다. 채택 기준은 미리 정했다: 단순 보유보다 샤프와 최대 낙폭이 "
                        + "둘 다 낫고, 앞·뒤 구간 모두에서 그럴 때만 채택한다.",
                "파라미터(추세 이동평균·완충은 설정값, 모멘텀 12개월·상위 2개)는 결과를 보고 바꾸지 않았다. 과거 성과는 미래를 보장하지 않으며 "
                        + "일봉으로는 장중 급락을 재현할 수 없다.");
    }
}
