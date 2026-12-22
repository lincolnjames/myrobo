package com.myrobo.stop;

import java.time.Instant;

/**
 * 비상 정지 기록 한 줄. 정지(active=true)와 재개(active=false)를 모두 남기고, 현재 상태는 가장 최근 줄이다.
 *
 * @param reason 정지·재개한 이유 (사람이 적는다)
 */
public record StopEvent(boolean active, String reason, Instant at) {
}
