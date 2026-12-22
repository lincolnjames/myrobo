# 배포 준비 (이슈 #12)

배포 플랫폼은 아직 정하지 않았다. 이 문서는 어디에 올리든 같은 컨테이너 이미지와 환경변수 규칙을 쓰기 위한 것이다.

## CI

`.github/workflows/ci.yml`

- **test**: PR과 main 푸시마다 `./gradlew test` (DB·네트워크 없이 도는 테스트 전부)
- **docker**: test 통과 뒤 이미지를 빌드하고, 컨테이너가 비루트(uid ≠ 0)로 뜨는지와 이미지 안에 `.env`가 없는지 확인

## 이미지

```powershell
docker build -t myrobo .
# 호스트의 127.0.0.1에만 게시한다. 0.0.0.0:8080:8080 으로 게시하지 않는다
docker run --rm -p 127.0.0.1:8080:8080 --env-file .\myrobo.env myrobo
```

`myrobo.env`는 비밀값이 들어 있으니 저장소 밖에 두거나 `.gitignore`의 `*.env`에 걸리는 이름을 쓴다.

### 접속 범위 (바꾸지 말 것)

- 앱은 기본으로 `127.0.0.1`에만 열린다(`application.yml`의 `server.address`). 컨테이너 안에서는 바깥 네트워크 인터페이스로 닿아야 하므로 이미지가 `SERVER_ADDRESS=0.0.0.0`을 준다.
- 그 대신 호스트에 게시할 때는 반드시 `127.0.0.1`로만 연결한다.
- `LocalRequestGuard`가 Host 헤더가 localhost가 아닌 요청을 거부하고, `/api/`·`/internal/` 변경 요청에 `X-Robo-Request: 1` 헤더를 요구한다. 이 보호는 컨테이너에서도 그대로다.
- 원격에서 화면을 보려면 터널(VPN, SSH 터널 등)로만 접근한다. 인터넷에 직접 공개하지 않는다.

## 환경변수 (이름만. 값은 플랫폼의 시크릿 기능에 넣는다)

| 이름 | 필수 | 용도 |
| --- | --- | --- |
| `DB_URL` | 필수 | Supabase Session pooler JDBC URL |
| `DB_USER` | 필수 | `postgres.<project-ref>` 형식 |
| `DB_PASSWORD` | 필수 | DB 비밀번호 |
| `TIINGO_KEY` | 필수 | 일봉 수집 |
| `FINNHUB_KEY` | 필수 | 휴장일·뉴스·실적 일정 |
| `KOREAEXIM_KEY` | 선택 | 환율(없으면 Frankfurter로 대체) |
| `SEC_USER_AGENT` | 선택 | SEC EDGAR 공시 조회 |
| `TELEGRAM_BOT_TOKEN`, `TELEGRAM_CHAT_ID` | 선택 | 알림 |
| `HEALTHCHECK_URL`, `HEALTHCHECK_BACKUP_URL` | 선택 | healthchecks.io 완료 신호 |
| `ROBO_BROKER_MODE` | 선택 | `off`(기본) / `dry-run` / `paper`. 운영 DB에서는 `off` |
| `ROBO_EMERGENCY_STOP` | 선택 | `true`면 기동부터 비상 정지(증권사로 새 주문을 보내지 않음). API로는 풀 수 없고 환경변수를 지우고 다시 켜야 함 |
| `KIS_APP_KEY`, `KIS_APP_SECRET`, `KIS_ACCOUNT`, `KIS_MODE` | 선택 | 한국투자증권(모의투자만 지원) |
| `ROBO_CONFIG_PATH` | 선택 | 규칙 파일 경로(기본 `config/robo-config.yml`) |
| `BACKUP_DIR` | 선택 | 주간 백업 zip 위치 |
| `JAVA_OPTS` | 선택 | JVM 옵션(기본 `-XX:MaxRAMPercentage=70 -XX:+UseSerialGC`) |

## 알아둘 것

- **규칙 파일**: `config/robo-config.yml`은 이미지에 그대로 복사된다. 해시는 CRLF를 정규화해서 계산하므로 Windows와 리눅스에서 같은 값이 나온다. 규칙을 바꾸면 이미지를 다시 빌드해야 하고, DB의 승인 기록과 해시가 맞아야 앱이 뜬다.
- **주간 백업**: 컨테이너의 파일시스템은 재시작하면 사라진다. 배포할 때 `BACKUP_DIR`을 영구 볼륨에 두거나 백업 위치를 따로 정해야 한다(후속 작업).
- **시간대**: 앱은 Asia/Seoul과 America/New_York을 코드에서 명시해서 쓰므로 컨테이너의 시간대에 의존하지 않는다.
- **메모리**: Spring Boot 앱이라 512MB 이상, 여유 있게 1GB를 권한다.
- **다음 단계**: 배포 플랫폼 선택, 시크릿 주입, 배포 자동화(CD), 장중 감시용 상시 가동.
