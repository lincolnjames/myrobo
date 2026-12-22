package com.myrobo.web;

import com.myrobo.stop.StopService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.function.Function;

/**
 * 비상 정지 조작. 서버가 127.0.0.1에만 열려 있고, 변경 요청이라 X-Robo-Request: 1 헤더가 필요하다 (LocalRequestGuard).
 * 본문은 JSON {@code {"reason": "이유"}} — 이유가 없으면 400. 자동 재개는 없다.
 * 한글 이유는 tools/emergency-stop.ps1이 UTF-8로 보내 준다.
 */
@RestController
public class StopController {

    private static final String JSON = "application/json;charset=UTF-8";
    private static final int HISTORY = 20;

    /** @param reason 정지·재개하는 이유 (1~200자) */
    public record ReasonRequest(String reason) {
    }

    private final StopService service;

    public StopController(StopService service) {
        this.service = service;
    }

    /** 증권사로 새 주문을 보내지 않게 한다. 이미 정지 중이면 changed=false. */
    @PostMapping(value = "/internal/emergency-stop", produces = JSON)
    public ResponseEntity<Map<String, Object>> stop(@RequestBody(required = false) ReasonRequest body) {
        return run(body, service::stop);
    }

    /** 정지를 푼다. 정지 전에 만든 미전송 주문안은 만료되고, 정지 중이 아니면 409. */
    @PostMapping(value = "/internal/emergency-stop/resume", produces = JSON)
    public ResponseEntity<Map<String, Object>> resume(@RequestBody(required = false) ReasonRequest body) {
        return run(body, service::resume);
    }

    /** 현재 상태와 최근 기록. */
    @GetMapping(value = "/api/emergency-stop", produces = JSON)
    public StopService.View status() {
        return service.view(HISTORY);
    }

    private static ResponseEntity<Map<String, Object>> run(ReasonRequest body,
                                                          Function<String, StopService.Result> action) {
        try {
            StopService.Result r = action.apply(body == null ? null : body.reason());
            return ResponseEntity.ok(Map.of("ok", true, "active", r.event().active(), "changed", r.changed(),
                    "expiredPlans", r.expiredPlans(), "reason", r.event().reason()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "error", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("ok", false, "error", e.getMessage()));
        }
    }
}
