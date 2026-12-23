# myrobo — 작업 안내 (Claude Code용)

본인 한 명이 자기 돈으로 쓰는 개인용 로보어드바이저. 코어-위성 자산배분, 미국 시장만.
증권사 API가 없어서 1단계는 반자동: 시스템이 주문안을 계산하고, 사람이 삼성증권 앱에서 직접 주문한다.

- 사용자: 신입 백엔드 개발자(Java/Spring). 설명과 커밋 메시지는 **한국어**. Windows + PowerShell
- 우선순위: **1) 주문 안전성 2) 수익률 3) 법적 문제 없음**. 애매하면 더 안전한 쪽으로
- 설계 문서: README의 아키텍처·알고리즘 명세 링크

## 명령

```powershell
.\gradlew.bat test      # DB·네트워크 없이 도는 테스트 전부 (현재 108개 = 단위 93 + 골든 15)
.\gradlew.bat bootRun   # 환경변수 DB_URL, DB_USER, DB_PASSWORD, TIINGO_KEY, FINNHUB_KEY 필요 (KOREAEXIM_KEY는 선택)
```

- 화면: http://localhost:8080 (127.0.0.1에만 바인딩)
- 수동 수집: `Invoke-RestMethod -Method Post -Headers @{'X-Robo-Request'='1'} http://localhost:8080/internal/jobs/collect`
- 콘솔 한글이 깨지면 `chcp 65001`
- CI(`.github/workflows/ci.yml`): PR·main 푸시마다 `gradlew test` + 이미지 빌드. 컨테이너·환경변수·접속 범위 규칙은 [docs/deployment.md](docs/deployment.md)
- 스택: Java 17(사용자 JDK는 26이라 Gradle 9.4.1 필요), Spring Boot 4.1, Supabase Postgres 17(Session pooler), Flyway

## 패키지

| 패키지 | 역할 | Spring 의존 |
| --- | --- | --- |
| `portfolio` | 리밸런싱 엔진 `RebalancePlanner`, 비중 평가 `Valuation` | 없음 (순수) |
| `guard` | 안전 검증 `SafetyGuard` (규칙 11개) | 없음 (순수) |
| `plan` | 주문 일정, 분할 결정 `PlanDecider`, 주문안 저장·상태 | 있음 |
| `holdings` | 잔고 스냅샷 입력·저장, 설정→DB 기준 데이터 동기화 | 있음 |
| `collector` | Tiingo 일봉, Finnhub 휴장일, 환율(수출입은행→Frankfurter), `MarketCalendar` | 수집 로직은 없음 |
| `common.config` | `robo-config.yml` 로딩·검증·해시 승인 | 일부 |
| `web` | REST 컨트롤러, 로컬 전용 보호 필터 | 있음 |
| `ops` | 매일 08:00 작업 `DailyJob`(수집 → 주문안 → 알림), 10분마다 `Ticker`(따라잡기·주기 작업), 텔레그램 알림 `Notifier`, 배치 기록 job_run, 수동 실행 | 있음 |
| `broker` | 한국투자증권 예약주문 전송: `KisClient`(요청 형식), `OrderPlanner`·`ReservationWindow`(순수), `OrderDispatcher` | 조립만 |
| `stop` | 비상 정지 스위치(이슈 #14): `EmergencyStop`(순수, fail-closed)·`StopService`(알림·재개 시 미전송 주문안 만료). `POST /internal/emergency-stop`(+`/resume`)·`GET /api/emergency-stop`, 손쉬운 조작은 `tools/emergency-stop.ps1` | 조립만 |
| `backtest` | 일봉 백테스트(이슈 #10): `BacktestEngine`(다음 날 수정 시가 체결)·`Metrics`·전략(`CoreRulesStrategy`는 운영 `PlanDecider`→`RebalancePlanner` 재사용, `FixedWeightStrategy`는 단순 보유·월간 리밸런싱, 실험 전략 `TrendFilterStrategy`·`MomentumRotationStrategy`·`TrendCoreStrategy`는 이슈 #18). 엔진은 워밍업·거래 비용(0.1%)·종가 기록(`History`, 미래 없음)을 지원하고, 모든 전략이 같은 날 시작한다. 파라미터는 설정값(`satellite.trendFilter`) 또는 고정값이며 **결과를 보고 바꾸지 않는다**. 채택 기준: 단순 보유보다 샤프·최대 낙폭이 둘 다 낫고 앞·뒤 구간 모두에서 그럴 때만. `GET /api/backtest`(읽기 전용, 달러 기준) | 엔진은 없음, `BacktestService`·`JdbcPriceHistory`만 |

## 지켜야 할 규칙

- **규칙의 원본은 `config/robo-config.yml` 하나.** 코드에 숫자를 하드코딩하지 않는다
- **설정 파일을 함부로 고치지 않는다.** 앱이 파일 SHA-256을 DB `rule_change`의 승인 기록과 비교해 다르면 시작을 거부한다.
  현재 승인 해시 `86fe315b…` (version 2026.10.1). 실행 설정은 `application.yml`에 둔다
- **리밸런싱 규칙을 바꿀 때**: `tools/rebalance_ref.py`를 먼저 고치고 → `cd tools; python gen_cases.py`로 `golden_cases.json`을 다시 만든 뒤 → Java를 맞춘다.
  **정답 JSON이나 테스트 기대값을 손으로 고치지 않는다**
- **금액은 BigDecimal / numeric.** float·double 금지. 주수는 long/bigint
- **안전 검증은 엔진 결과를 믿지 않고 입력에서 다시 계산한다.** 하나라도 어기면 주문안 전체 폐기(REJECTED). 일부만 실행하는 경로를 만들지 않는다
- **주문안 상태**: DRAFT → SENT(검증 통과) / REJECTED(실패). SENT → DONE(체결 입력) / EXPIRED(3거래일 경과). 상태 전이는 `PlanRepository.transition(id, from, to)`로만
- **비상 정지**: 켜져 있으면 `OrderDispatcher`가 모드와 상관없이 증권사로 아무것도 보내지 않는다(주문안 계산·알림·수집·체결 반영은 계속). **상태를 읽지 못하면 정지로 본다(fail-closed)**. 이유 필수, 기록은 `emergency_stop`(V8)에 추가만, 자동 재개 없음. 재개하면 정지 전에 만든 미전송 SENT 주문안은 EXPIRED로 만료(만료에 실패하면 재개 안 함). `ROBO_EMERGENCY_STOP=true`는 API로 풀 수 없다. 매일 평가에서 낙폭 경보가 **LIMIT 단계로 올라서는 순간**(UP) `LimitStop`이 자동으로 정지한다(이유 "낙폭 한도 도달 (자동)", 이미 정지 중이면 무동작, 재개는 사람이). 이 흐름을 우회하는 전송 경로를 만들지 않는다
- **미완료 주문안은 계좌당 하나, 하루 한 건**: 계좌 advisory lock + 부분 유니크 인덱스 + idempotency_key. 이 장치들을 우회하지 않는다
- **비밀값은 환경변수로만.** 저장소가 public이다. 키·비밀번호를 파일·로그·커밋에 넣지 않는다
- **DB는 `robo` 스키마 + 모든 테이블 RLS.** 마이그레이션은 이미 적용된 파일(V1~V3)을 고치지 않고 다음 번호(V4…)로 추가한다.
  RLS를 켤 때 스키마 전체 반복문을 쓰지 않는다 (Flyway가 잡고 있는 `flyway_schema_history`에 막혀 타임아웃)
- **변경 요청(POST/PUT/DELETE)은 `X-Robo-Request: 1` 헤더 필수**, Host는 localhost만 (`LocalRequestGuard`)
- 한국 날짜(Asia/Seoul)와 미국 거래일(America/New_York)을 섞지 않는다. 한국 날짜 D에 만든 주문안은 뉴욕 거래일 D(휴장이면 다음 거래일) 장에서 넣는다고 본다 (`TradingSchedule`)

## 겪었던 함정

- Java 텍스트 블록 두 개를 `+`로 이으면 둘째 블록 앞 공백이 사라진다 (`from order_planwhere`). 이어 붙일 땐 일반 문자열로
- SQL을 바꾸면 실제 Postgres에서 한 번 돌려 볼 것. 단위 테스트는 DB 없이 돈다
- JSON 응답에 한글이 깨지면 `produces = "application/json;charset=UTF-8"`
- Postgres `now()`는 트랜잭션 시작 시각이다. 같은 트랜잭션에서 주문안을 닫고(updated_at) 잔고를 저장하면(entered_at) 두 값이 같아져
  `HOLDINGS_AFTER_LAST_PLAN`(잔고가 닫힌 시각보다 **나중**이어야 함)에 걸린다. 체결 입력에서 주의

## 현재 상태 (2026-10-27)

- 완료: 엔진(골든 15개), 설정 승인, 데이터 수집, 잔고 입력 화면, 안전 검증, 주문안 만들기·저장·만료, 화면의 주문안 섹션
- 사용자 PC에서 Supabase에 V1~V3 적용, 테스트·화면 동작 확인 완료
- 목표 시작일 `goal.startDate` = **2026-11-02**. 그 전에는 주문안이 발송되지 않는다.
  현재 잔고(BIL 위주)는 필요한 매매가 163%라 11-02(월, 주·월 첫 거래일)부터 매주 25% 이내로 나눠 진행된다

## 주문안 미리보기 (이슈 #7, 실제 DB 확인 전)

- `GET /api/plans/preview` (`PlanService.preview()`, 응답 조립은 순수 `PlanPreview`): 지금 주문안을 만들면 나올 매매(종목·방향·주수·예상 금액)와 종목별 현재·목표·매매 후 비중, 안전 검증 결과, 예상 결과(`predicted`: SENT/REJECTED/NO_ACTION/OPEN_EXISTS/ALREADY_TODAY)
- 만들기와 같은 일정·엔진·검증 코드(`build`, `guardInput`)를 쓴다. 새 계산 규칙이 아니므로 골든 케이스와 무관
- **DB에 쓰지 않는다** (만료 처리·잠금·저장 없음, readOnly 트랜잭션). 대신 만들기가 할 만료를 따라 한다: `findOverdue`(`EXPIRE_OVERDUE`와 같은 조건 `OVERDUE_WHERE`)로 만료될 주문안을 찾아 미완료로 치지 않고(`expiringPlanId`), 지난 주문안이 닫힌 시각을 지금으로 둬서 검증한다 → 그 뒤 잔고를 다시 넣지 않았으면 만들기처럼 REJECTED
- 결과 판정 순서는 `PlanService.decideOutcome` 하나를 만들기·미리보기가 같이 쓴다. 미완료 주문안이 있으면 검증 목록의 NO_OPEN_PLAN도 실패로 나온다
- 미리보기는 주문 근거가 아니다. 주문은 저장·검증된 주문안으로만

## 체결 입력 (구현됨, 실제 Postgres 확인 전)

`POST /api/plans/{id}/executions` (`ExecutionService`, 순수 계산은 `ExecutionInput`). 아래 명세대로 구현했고 단위 테스트는 통과.
**새 SQL(`execution`·`cash_ledger` insert, `clock_timestamp()` 잔고 저장)은 아직 실제 DB에서 안 돌려 봄.** 11-02 전에 한 번 확인할 것.
추가로 정한 것: 주문안 생성 뒤에 직접 입력한 잔고가 있으면 이중 반영 위험이라 거부(409), 만료된 주문안은 받지 않음(수동 잔고 입력으로 처리), 미체결 줄은 `execution`에 저장하지 않음.

명세 (원문):

1. 발송(SENT) 주문안의 줄마다 실제 체결 수량·가격·수수료 입력 → `execution` 테이블. 수량은 0(미체결) 이상, 계획 수량 이하
2. 실제 환전(달러 받은 금액, 원화 쓴 금액) 입력 → `cash_ledger`(type FX). 예상 대비 실제 환율 차이를 기록해 1% 버퍼가 충분한지 본다
3. 저장하면 한 트랜잭션에서 주문안 SENT → DONE, 그리고 직전 잔고 ± 체결분으로 새 잔고 스냅샷(기준일 = 오늘 한국 날짜)을 만든다.
   위 `now()` 함정 때문에 순서·시각 처리를 정해야 함 (예: 체결로 만든 스냅샷은 닫힌 시각 이후로 인정되게 `clock_timestamp()` 사용)
4. 일부만 체결돼도 실제 체결분만 반영. 저장 뒤 화면에서 증권사 앱 잔고와 맞는지 확인하라고 안내
5. 테스트: 전량 체결, 일부 체결, 미체결, 계획보다 많이 입력(거부), SENT가 아닌 주문안(거부), 체결 뒤 바로 다음 주문안을 만들 수 있는지

## 자동 생성·알림 (구현됨, 앱 기동·텔레그램 확인 전)

- `DailyJob`이 08:00 KST에 수집 → (수집 오류 없을 때만) `PlanService.create()` → 알림. 예약은 여기 하나뿐(`CollectorJob`은 수집 한 번만). 주문은 여전히 사람이 한다
- 수집에 오류가 있으면 그날 주문안을 만들지 않고 알림. 경고만 있으면 계속. `robo.daily.auto-plan=false`면 수집만
- 알림: SENT, REJECTED, 수집·단계 오류, 미완료 주문안 리마인드, 데이터 검증에 걸린 "주문 없음". 조용한 경우: 정상 "주문 없음", 오늘 이미 있음. 총자산 같은 합계는 외부로 보내지 않는다
- 환경변수 `TELEGRAM_BOT_TOKEN`, `TELEGRAM_CHAT_ID` 둘 다 있어야 켜짐. 토큰은 URL에 들어가므로 로그·예외에 URL을 찍지 않는다
- 수동: `POST /internal/jobs/daily`(전체 실행, 알림도 실제 전송), `POST /internal/jobs/notify-test`(테스트 알림). 둘 다 `X-Robo-Request: 1` 필요

## 완료 신호·따라잡기 (구현됨, 실제 DB·healthchecks.io 확인 전)

- 완료 신호: `DailyJob.run()` 끝에 `HEALTHCHECK_URL`(healthchecks.io 핑 URL, 비밀 키 포함이라 환경변수로만)로 POST. 정상이면 URL, 사람이 볼 일(수집 오류·중단, 주문안 폐기·오류, 알림 전송 실패)이면 `URL/fail`에 `collection=… plan=…` 같은 짧은 코드만 실어 보낸다. 정상 "주문 없음"·오늘 이미 있음·수집만(auto-plan=false)은 성공. URL은 로그에 찍지 않는다
- 앱이 죽거나 PC가 꺼져 신호가 끊기면 감시 서비스(하루 1번, 유예 2시간 정도로 설정)가 알려 준다. `HEALTHCHECK_URL`이 없으면 꺼짐
- 알림 전송 실패: 알림이 켜져 있는데 보내지 못하면 `job_run`에 `notify-daily` FAILED를 남기고, 다음에 보내는 첫 알림 앞에 "지난번 알림이 전송에 실패했어요"를 붙인다(전달되면 SUCCESS로 덮어 멈춤). 알림이 꺼진 상태는 실패로 치지 않는다
- 따라잡기: 기동 60초 뒤부터 10분마다(`Ticker`) 오늘(KST) 08:10 이후인데 오늘 끝난 `plan-daily` 기록이 없으면 `run()`을 돌린다(`robo.daily.catch-up`, `catch-up-after`, `catch-up-delay-seconds`, `check-interval-seconds`). PC가 08:00에 절전이어도 깨어난 뒤 다음 확인 때 돈다. 수집·auto-plan이 꺼져 있으면 안 한다. 같은 날 같은 프로세스에서는 한 번만 시도한다(수집이 예외로 중단된 날 실패 알림이 반복되지 않게). 다시 기동하면 다시 시도된다
- 사용자 확인: 앱 기동 로그에 "완료 신호 켜짐", `POST /internal/jobs/daily` 뒤 healthchecks.io 화면에 핑이 찍히는지, 같은 날 다시 기동해도 따라잡기가 또 돌지 않는지(`tools/`의 SQL로 `job_run` 확인)

## 주간 백업·복구 (둘 다 실제 DB에서 확인함. 복구는 2026-10-28 새 Supabase 프로젝트에서 시험: 16개 테이블 해시 일치, id 번호 이어짐)

- 매주 일요일 09:00 KST(`robo.backup.cron`), 앱을 켰을 때 최근 8일 안에 성공한 백업이 없으면 60초 뒤 한 번 따라잡는다. 결과는 `job_run`의 `backup-weekly`, 실패하면 텔레그램(성공은 조용), 별도 체크 `HEALTHCHECK_BACKUP_URL`(주기 7일)로 완료 신호
- 방식: `robo` 스키마의 모든 테이블(시세·환율 포함, 새 테이블은 자동 포함)을 PostgreSQL `COPY`로 CSV로 내보내 `myrobo-YYYY-MM-DD.zip` 하나로 묶는다. pg_dump 불필요. 한 스냅샷(REPEATABLE READ)에서 읽고, 테이블마다 내보낸 행 수 = `count(*)` 확인, 다 쓴 뒤 zip을 다시 열어 해시 검증하고서야 제 이름으로 옮긴다. 실패하면 `.part`를 지우고 기존 백업은 건드리지 않는다. 성공한 뒤에만 최근 8개(`robo.backup.keep`) 밖을 지운다
- 위치: `robo.backup.dir` (환경변수 `BACKUP_DIR`, 기본 `~/myrobo-backups`). 잔고·체결 내역이 들어 있어 클라우드 동기화 폴더로 지정하면 노출 범위를 알고 선택해야 한다. zip 암호화는 아직 없음
- 수동: `POST /internal/jobs/backup`
- 복구(재해용): `POST /internal/jobs/restore?file=myrobo-YYYY-MM-DD.zip&confirm=RESTORE`. 새 Supabase 프로젝트에서 앱을 한 번 켜 스키마(Flyway)를 만든 뒤 실행한다. zip 해시를 먼저 검증하고, 마이그레이션 버전·테이블 구성이 같아야 하며, 앱이 시작 때 채우는 기준 데이터(goal·account·instrument) 외에 데이터가 하나라도 있으면 거부한다. 한 트랜잭션이라 실패하면 아무것도 안 바뀐다. 끝나면 id 자동 번호를 이어 붙인다
- 새 테이블을 추가하는 마이그레이션을 만들면 백업에는 자동으로 따라온다. 빈 DB로 앱을 처음 켤 때 스스로 채우는 테이블(지금은 기준 데이터 goal·account·instrument와 설정 최초 승인 rule_change)이 늘면 `BackupRestore.BOOTSTRAPPED`에도 추가해야 한다. 안 하면 복구가 "비어 있지 않은 테이블"로 거부된다
- 잔고 테이블(holding_snapshot·cash_balance)이 모두 비어 있으면 백업하지 않는다(실패로 남음). 복구하려고 새 DB로 앱을 켰을 때 빈 DB 백업이 좋은 백업을 덮어쓰지 않게
- **복구 절차(재해 때)**: ① 새 Supabase 프로젝트 ② 앱을 아래 덮어쓰기로 띄운다: `SERVER_PORT=8081`, `BACKUP_DIR=<zip 사본만 둔 폴더>`, `ROBO_COLLECTOR_ENABLED=false`, `ROBO_DAILY_CATCH_UP=false`, `ROBO_BACKUP_ENABLED=false`, 텔레그램·healthcheck 변수 없음 (수집·따라잡기·자동 백업이 복구 전에 DB에 쓰거나 알림을 보내지 않게) ③ `POST /internal/jobs/restore?file=...&confirm=RESTORE` ④ `/internal/jobs/backup`으로 재백업해 원본 manifest와 해시 비교 ⑤ 평소 환경변수로 재기동. 시험 때 쓴 스크립트 틀: 덮어쓰기 값과 같은 형태로 다시 만들면 된다 (비밀값이 들어가므로 저장소 밖에)
- Windows PowerShell 5.1은 BOM 없는 UTF-8 .ps1의 한글을 잘못 읽어 구문 오류를 낸다. 사용자에게 만들어 주는 스크립트는 BOM을 붙이거나 주석을 영문으로

## 일별 평가액·낙폭 경보 (실제 DB에서 첫 기록 확인함 2026-10-27. 이어 붙이기·경보는 다음 날 기록부터 실제로 돈다)

- 매일 작업에서 수집이 오류 없이 끝나면 주문안 전에 `ValuationService`가 오늘(KST) 한 줄을 `valuation_daily`(V4)에 기록한다. 자동 주문안이 꺼져 있어도 돈다. 같은 날 다시 돌면 덮어쓴다
- 낙폭은 평가액이 아니라 지수(시작 100)로 잰다: 직전 기록 시점의 보유 수량·현금을 지금 가격·환율로 다시 평가한 비율만 이어 붙인다. 그래서 입출금·매매는 수익률에 안 들어간다(출금이 하락으로 잡히지 않음). 원화 기준(환율 포함). 분할·배당락은 `corporate_action`으로 보정한다
- 가격·환율은 기록 날짜 **전날까지**의 마지막 값을 쓴다(08:00에 보이는 값과 같게 맞춰, 다음 날 같은 날짜를 다시 조회해도 이어 붙이는 구간이 어긋나지 않게)
- 경보 단계 = 넘은 경보선 수. `guard.drawdownAlerts`(15 ALERT, 20 STOP_SATELLITE_BUYS) 다음에 `goal.maxDrawdownPct`(25)를 LIMIT 단계로 둔다. 오를 때 즉시, 내릴 때는 그 경보선보다 2%p 더 회복해야 한다(경보선 근처 반복 방지). 단계가 오를 때 한 번, 0으로 돌아올 때 "경보 해제" 한 번 알린다. 퍼센트만 보내고 금액은 안 보낸다
- STOP_SATELLITE_BUYS는 위성이 모의 운용이라 지금은 기록만 한다. 위성 엔진을 만들 때 `valuation_daily.alert_level`을 읽어 막는다(경보 후 30일 규칙 완화 금지도 이 기록으로)
- 평가 실패(가격·환율 없음)는 주문안을 막지 않고 완료 신호를 실패로 보낸다. 잔고 입력 전·코어 계좌 없음은 SKIPPED(정상)
- 조회: `GET /api/valuation?days=60` (경보 단계 + 최근 기록). 화면(index.html)의 "평가액과 낙폭" 카드가 이걸 그린다: 고점 대비·경보 단계·지수·직전 대비, 경보 중·기록 오래됨·첫날 안내, 최근 기록 표. 기록이 쌓이면 지수 추이 그래프 추가 후보
- 한계: 과거 환율이 거의 없어 기능을 켠 날부터 기록한다. 잔고를 늦게 입력하면 그사이 며칠은 이전 수량으로 계산된다. 이미 기록한 날은 나중에 잔고를 고쳐도 다시 계산하지 않는다
- 사용자 확인: 앱 재기동(Flyway V4) → `/internal/jobs/daily` 응답의 `valuation`이 RECORDED → `GET /api/valuation`에 오늘 줄. 스키마가 4가 되므로 V3 백업은 새 DB에 복구되지 않는다 → 바로 수동 백업을 한 번 만든다

그다음: README의 1단계 남은 작업은 이것으로 끝. 후보는 2단계(계좌·모의투자 키 준비 뒤), 기록이 쌓이면 화면에 지수 추이 그래프.

## 2단계: 자동 주문 (한국투자증권, 진행 중 · 이슈 #3)

목표: 사용자가 돈을 넣으면 알아서 굴려 준다 (본인 계좌 자동매매. 남의 돈을 맡는 서비스가 아니라 투자일임 규제 대상이 아님).
삼성증권은 개인용 주문 API가 없어서, 주문 API가 있는 **한국투자증권(KIS Developers)** 계좌로 옮긴다.
2026-11-02 결정: 삼성증권엔 실제 자금이 없었음(운영 DB의 BIL 100주·주문안 #2~#4·10-27부터 평가 기록은 시험 데이터) → 이전 없이 한국투자증권을 주 거래 증권사로. 실전 전환 때 운영 DB 기록을 비우고 새로 시작한다.

### 구현됨: 예약주문 전송 (`broker` 패키지, V5·V6)

- 사용자 준비 완료: 계좌·해외주식 거래·상시 모의투자·KIS Developers 모의 앱키. 환경변수 `KIS_APP_KEY`, `KIS_APP_SECRET`, `KIS_ACCOUNT`(8자리-2자리), `KIS_MODE=paper`
- `robo.broker.mode`(`ROBO_BROKER_MODE`): `off`(기본, 운영) | `dry-run`(토큰·매수 가능 금액 조회까지, 보낼 주문을 PLANNED로 기록·알림) | `paper`(모의 예약주문 접수). 모르는 값·`KIS_MODE`가 paper가 아니면 시작 거부. 실전은 아직 없음
- 흐름: `Ticker`(10분마다, `robo.daily.check-interval-seconds`) → 따라잡기(그날 한 번만 시도) → `OrderDispatcher.tick()`: SENT 주문안 → 이 모드로 보낸 적 있으면 끝 → `ReservationWindow`(한국 10:05~ / 16:25~16:50 제외 / 뉴욕 09:10 마감, 주문일~유효기한 안) → `OrderPlanner`(매도 먼저, 지정가 = 예상가 ±`limit-buffer-pct`(1%) 매수 올림·매도 내림, 한 건·하루 한도, 거래소 코드 필수, 환전 필요한 주문안 거부) → 매수 가능 금액으로 단계 결정 → `broker_dispatch` PENDING을 **먼저** 넣고(주문안·모드·단계당 unique) 줄마다 SENDING 저장 → 접수 → 결과
- 단계(V6 `phase`): 지금 현금으로 매수가 되면 ALL(매도 먼저, 한 번에). 모자라지만 매도 예상 대금(지정가 기준)을 더하면 되면 오늘은 SELL만, 다음 거래일 이후 매수 가능 금액이 충분해지면 BUY. 예약 매도·매수는 같은 장 시작에 함께 나가 매도 대금을 같은 날 쓸 수 있다고 기대하지 않는다. 매수 대기는 기록 없이 매 틱 확인(알림 한 번), 그래도 모자라면 차단. SELL이 실패·차단이면 BUY로 잇지 않는다
- 한 줄이라도 접수에 실패하면 거기서 멈추고, **이번 시도에서 이미 접수된 줄을 나중 것부터 예약 취소**한다(일부만 실행 금지). 취소도 실패하면 CANCEL_FAILED + "증권사 앱에서 직접 취소" 알림. 자동 재전송 없음. 조회 실패 같은 일시적 문제는 기록 없이 다음 틱에 재시도(알림은 주문안마다 한 번)
- 예약 취소(`order-resv-ccnl`, VTTT3017U, 접수일자 + ODNO): **모의 서버는 성공해도 `rt_cd=1`**을 준다(2026-11-02 확인: 40720000 취소 완료, 다시 취소하면 40830000 정정/취소된 예약주문). 그래서 취소 결과는 `KisClient.cancelled()`(rt_cd 0 또는 위 두 코드)로 본다
- KIS 사양(공식 예제 + 모의 실제 응답): 모의 서버 `openapivts…:29443`, TR ID는 실전 첫 글자 → V. 토큰 24시간·발급마다 알림톡·1분 1회 → 메모리 재사용. 시세 EXCD=`AMS`, 주문·잔고 OVRS_EXCG_CD=`AMEX`(4종목 접수 확인). 예약 접수 응답은 `output.ODNO`만 → 접수일자는 저장 시 오늘 한국 날짜. 모의 미국 주문은 지정가만, 예약주문 조회(`order-resv-list`)는 모의 불가 → 결과는 주문체결내역(`inquire-ccnl`, VTTS3035R)으로
- 호출 한도: 모의는 낮다. 2026-11-02 첫 접수 때 응답이 느린 직후 요청이 `EGW00201 초당 거래건수 초과`로 거절됨 → 간격(1.1초)을 **응답 받은 시각부터** 재고, EGW00201만 2·4초 쉬고 최대 3번 재시도(관문에서 거절된 것이라 중복 없음)
- 시험: `tools/run-paper.ps1 -Mode setup|dry-run|paper` (시험용 Supabase DB + 포트 8081, 운영 DB_URL과 같으면 멈춤). `tools/kis-probe.ps1`은 읽기 전용 연결 확인(`-FillsOnly`: 잔고·주문체결내역만)
- 2026-11-02 모의 결과: 시험용 DB에 잔고 $100,000 → 주문안 #1(매수 VTI 26·SCHR 345·BIL 45·GLDM 36) 드라이런 OK → paper로 VTI·SCHR·BIL 접수(ODNO 267~269), GLDM은 EGW00201(위 수정 전)
- 2026-11-03 모의 체결 확인(`tools/kis-probe.ps1 -FillsOnly`): 예약 267~269가 장 시작(11-02 23:30 KST)에 **새 주문번호 36617~36619**로 나가 전량 체결(VTI 26 @373.435, SCHR 345 @24.06, BIL 45 @91.41). 원주문번호는 0, 주문일 `ord_dt`는 한국 날짜, 주문 단가 `ft_ord_unpr3`는 보낸 지정가와 정확히 같음. 체결내역에 **수수료 칸 없음**(모의 체결금액 = 수량 × 단가). 잔고는 `inquire-balance`(VTTS3012R)의 `ovrs_cblc_qty`·`pchs_avg_pric`가 맞고, 체결기준 현재잔고(VTRP6504R)는 모의에서 수량 0. 모의 계좌 달러 예수금은 0(원화로 삼). NASD로 잔고를 조회해도 AMEX 종목이 나옴

### 구현됨: 체결 반영 (`FillReconciler`, V7)
- `Ticker`마다 SENT 주문안의 접수 줄(SUBMITTED·CANCEL_FAILED 중 `fill_status` 빈 것)을 본다. 그 장이 끝난 뒤(뉴욕 17:00)에만 조회. SELL만 접수되고 BUY 시도 전이면 유효기한 마지막 장이 끝날 때까지 기다린다
- 짝 맞추기: 주문일 + 종목 + 매수매도 + 수량 + 지정가 (예약 번호 ≠ 실제 주문 번호). 정정·취소 줄(원주문번호 있음)은 제외. 없거나 둘 이상이면 멈춤
- 반영: `ExecutionService.saveFromBroker` — 화면 체결 입력과 같은 규칙(SENT일 때만 DONE, 주문안 뒤 잔고 직접 입력이면 거부)에 **반영 후 보유 수량이 증권사 잔고(설정의 거래소 코드마다 조회해 합침)와 종목마다 같을 때만** 저장. 체결가는 체결 평균가, 수수료 0, 체결 시각은 주문 시각(체결 시각 칸이 없음). 접수 안 된 줄·남은 수량은 미체결. 같은 트랜잭션에서 `broker_order`에 FILLED/PARTIAL/UNFILLED·실제 주문번호 기록
- 멈춤(아무것도 저장 안 함 + 알림 한 번): 짝 없음·중복, 수량 불일치(증권사 앱에서 손으로 거래했으면 여기 걸림), 이중 반영 위험. 현금은 대조하지 않음(모의 달러 예수금 0). 조회 실패는 다음 틱 재시도
- 만료 유예: 반영 전 접수 줄이 있으면 주문안을 유효기한 다음 거래일까지 만료시키지 않는다(`expireOverdue`의 graceDate). 마지막 장이 한국 시간 다음 날 새벽에 끝나기 때문. 반영이 막혀도 그 뒤엔 만료

### 다음
- 미체결 줄을 유효기한 안에서 다시 예약 (체결 반영이 생겼으니 이제 가능)
- 실전 전: 수수료 출처(체결내역에 없음), 현금 대조(실전 달러 예수금), 한도를 robo-config.yml(승인 대상)로, 코어 증권사 KIS로 변경 승인(삼성 때문에 빠진 SGOV·VGIT 재검토), 소액부터 (비상 정지는 구현됨, 이슈 #14)

**사용자가 할 일** (계좌 개설 전이면 먼저):
1. 한국투자증권 계좌 개설 (비대면) + **해외주식 거래 신청·환전 설정** (계좌만으로는 미국 주식 거래가 안 되는 경우가 많음)
2. **상시 모의투자 신청**
3. KIS Developers 서비스 신청 → 앱키·앱시크릿 발급 (계좌 단위). HTS ID에 `$`·`@`가 있으면 나중에 ID 변경 시 API 키 제한이 생길 수 있으니 신청 전에 확인
4. 앱키·앱시크릿은 채팅·파일·커밋에 넣지 말고 환경변수로만 (실제 주문이 나가는 키)

**확인해야 할 것 (2차 자료로는 확인 못 함, 공식 포털 apiportal.koreainvestment.com·GitHub koreainvestment/open-trading-api에서 직접 확인)**:
- 해외주식 주문이 **모의투자 서버에서도 되는지** (모의 서버 주소가 실전과 다름)
- 해외 호출 한도, **시장가 주문 가능 여부** (불가면 지정가 + 미체결 처리 필요)
- 토큰 발급 주기 (2차 자료: 약 24시간, 너무 자주 받으면 제한될 수 있음)

**설계 방향** (2026-11-02 승인: 예약주문, 시험용 DB에서 모의 시험):
- 엔진·안전 검증·주문안 상태 전이·알림은 그대로. 새로 만드는 건 증권사 어댑터(`BrokerGateway`)와 체결·잔고 동기화
- 흐름: SENT → API로 주문 전송 → 체결 조회 → DONE. 지금의 체결 입력은 반자동 모드·수동 보정용으로 남긴다
- "얼마를 넣으면": API로 현금 잔고를 읽어 늘어난 돈을 쌓인 현금으로 보고, 지금의 분할 구축 로직으로 나눠 산다
- 자동이 되면 버그 = 실제 주문이므로 안전장치 필수: 드라이런·모의투자부터, 주문 1건·하루 합계 한도, 비상 정지, 같은 주문 중복 전송 방지(주문 ID), 증권사 실제 잔고와 myrobo 기록을 매번 대조해 어긋나면 멈춤, 소액으로 몇 주 지켜본 뒤 금액 확대
- 순서: 반자동으로 첫 몇 주 돌려 엔진 확인 → 계좌·키 준비 → 설계안 승인 → 모의투자 키로 어댑터 구현(실제 응답을 보고) → 소액 실전
- 실제 응답 없이 어댑터를 먼저 만들지 않는다. 모의투자 키가 나온 뒤에 시작

## 커밋

- 커밋 메시지는 한국어로, 무엇을 왜 바꿨는지
- `git pull` 후 작업하고, 테스트가 전부 통과한 뒤에만 커밋·푸시
