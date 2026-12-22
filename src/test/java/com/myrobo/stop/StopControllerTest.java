package com.myrobo.stop;

import com.myrobo.stop.StopFixtures.FakeUnsentPlans;
import com.myrobo.stop.StopFixtures.MemoryStopStore;
import com.myrobo.stop.StopFixtures.RecordingNotifier;
import com.myrobo.web.StopController;
import com.myrobo.web.StopController.ReasonRequest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static com.myrobo.stop.StopFixtures.CLOCK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 응답 코드: 이유 없으면 400, 정지 중이 아닌데 재개하면 409, 정상이면 200. */
class StopControllerTest {

    private final MemoryStopStore store = new MemoryStopStore();

    private StopController controller() {
        return new StopController(new StopService(new EmergencyStop(store, false, CLOCK),
                new FakeUnsentPlans(), new RecordingNotifier()));
    }

    @Test
    void missingReasonIsABadRequest() {
        ResponseEntity<Map<String, Object>> r = controller().stop(new ReasonRequest(" "));

        assertEquals(HttpStatus.BAD_REQUEST, r.getStatusCode());
        assertTrue(store.events.isEmpty());
    }

    @Test
    void aMissingBodyIsABadRequestToo() {
        assertEquals(HttpStatus.BAD_REQUEST, controller().stop(null).getStatusCode());
    }

    @Test
    void stopThenStatusShowsItAsActive() {
        StopController c = controller();

        ResponseEntity<Map<String, Object>> r = c.stop(new ReasonRequest("점검"));

        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertEquals(true, r.getBody().get("ok"));
        assertTrue(c.status().active());
    }

    @Test
    void resumingWhenNotStoppedIsAConflict() {
        ResponseEntity<Map<String, Object>> r = controller().resume(new ReasonRequest("확인 끝"));

        assertEquals(HttpStatus.CONFLICT, r.getStatusCode());
    }

    @Test
    void resumeAfterStopWorks() {
        StopController c = controller();
        c.stop(new ReasonRequest("점검"));

        ResponseEntity<Map<String, Object>> r = c.resume(new ReasonRequest("확인 끝"));

        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertEquals(false, c.status().active());
    }
}
