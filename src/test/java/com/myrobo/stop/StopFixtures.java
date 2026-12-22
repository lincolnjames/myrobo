package com.myrobo.stop;

import com.myrobo.ops.Notifier;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 비상 정지 테스트용 가짜들. */
final class StopFixtures {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-22T10:00:00Z"), ZoneOffset.UTC);

    private StopFixtures() {
    }

    /** 메모리 기록. failReads면 읽을 때 DB 장애처럼 예외를 던진다. */
    static final class MemoryStopStore implements StopStore {
        final List<StopEvent> events = new ArrayList<>();
        boolean failReads;

        @Override
        public Optional<StopEvent> latest() {
            if (failReads) {
                throw new IllegalStateException("db down");
            }
            return events.isEmpty() ? Optional.empty() : Optional.of(events.get(events.size() - 1));
        }

        @Override
        public void append(StopEvent event) {
            events.add(event);
        }

        @Override
        public List<StopEvent> recent(int limit) {
            List<StopEvent> out = new ArrayList<>(events);
            java.util.Collections.reverse(out);
            return out.size() > limit ? out.subList(0, limit) : out;
        }
    }

    /** 보낸 알림을 모은다. */
    static final class RecordingNotifier implements Notifier {
        final List<String> messages = new ArrayList<>();

        @Override
        public boolean send(String text) {
            messages.add(text);
            return true;
        }

        @Override
        public boolean enabled() {
            return true;
        }
    }

    /** 만료시킬 미전송 주문안을 흉내 낸다. failOn이 있으면 그 주문안을 만료시킬 때 예외. */
    static final class FakeUnsentPlans implements StopService.UnsentPlans {
        final List<Long> unsent = new ArrayList<>();
        final List<Long> expired = new ArrayList<>();
        Long failOn;

        FakeUnsentPlans withUnsent(long... ids) {
            for (long id : ids) {
                unsent.add(id);
            }
            return this;
        }

        @Override
        public List<Long> unsentSentPlanIds() {
            return List.copyOf(unsent);
        }

        @Override
        public void expire(long planId) {
            if (failOn != null && failOn == planId) {
                throw new IllegalStateException("expire failed");
            }
            expired.add(planId);
        }
    }
}
