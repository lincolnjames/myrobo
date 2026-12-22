package com.myrobo.stop;

import com.myrobo.holdings.HoldingsService;
import com.myrobo.ops.Notifier;
import com.myrobo.plan.PlanRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;

/** 비상 정지 조립. 환경변수 ROBO_EMERGENCY_STOP=true면 기동 전부터 강제 정지. */
@Configuration
public class StopConfiguration {

    private static final Logger log = LoggerFactory.getLogger(StopConfiguration.class);

    static final String UNSENT = """
            select p.id from order_plan p
            where p.account_id = :account and p.status = 'SENT'
              and not exists (select 1 from broker_dispatch d where d.plan_id = p.id)
            order by p.id""";

    @Bean
    EmergencyStop emergencyStop(JdbcClient jdbc, Clock clock,
                                @Value("${robo.emergency-stop.forced:false}") boolean forced) {
        if (forced) {
            log.warn("ROBO_EMERGENCY_STOP=true: 비상 정지로 시작해요. 증권사로 새 주문을 보내지 않아요");
        }
        return new EmergencyStop(new JdbcStopStore(jdbc), forced, clock);
    }

    @Bean
    StopService.UnsentPlans unsentPlans(JdbcClient jdbc, PlanRepository plans, HoldingsService holdings,
                                        PlatformTransactionManager txm) {
        TransactionTemplate tx = new TransactionTemplate(txm);
        return new StopService.UnsentPlans() {
            @Override
            public List<Long> unsentSentPlanIds() {
                return jdbc.sql(UNSENT).param("account", holdings.state().account())
                        .query((rs, n) -> rs.getLong("id")).list();
            }

            @Override
            public void expire(long planId) {
                long account = holdings.state().account();
                // 상태 전이는 PlanRepository.transition으로만, 계좌 잠금 안에서 (다른 주문안 작업과 겹치지 않게)
                tx.executeWithoutResult(s -> {
                    plans.lock(account);
                    plans.transition(planId, "SENT", "EXPIRED");
                });
            }
        };
    }

    @Bean
    StopService stopService(EmergencyStop stop, StopService.UnsentPlans plans, Notifier notifier) {
        return new StopService(stop, plans, notifier);
    }

    /** 낙폭이 한도에 올라서는 순간 비상 정지를 자동으로 켠다 (매일 평가 뒤 DailyJob이 호출). */
    @Bean
    LimitStop limitStop(StopService stop, Notifier notifier) {
        return new LimitStop(stop, notifier);
    }
}
