package com.myrobo.stop;

import java.util.List;
import java.util.Optional;

/** 비상 정지 기록 저장소. 추가만 하고 고치거나 지우지 않는다. */
public interface StopStore {

    /** 가장 최근 기록. 없으면 한 번도 정지한 적이 없다. */
    Optional<StopEvent> latest();

    void append(StopEvent event);

    /** 최신순. */
    List<StopEvent> recent(int limit);
}
