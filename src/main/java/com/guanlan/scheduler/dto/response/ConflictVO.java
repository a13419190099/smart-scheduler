package com.guanlan.scheduler.dto.response;

import lombok.Data;

/** 冲突预检结果。 */
@Data
public class ConflictVO {
    private boolean conflict;
    private String reason;
    private Long conflictingScheduleId;

    public static ConflictVO ok() {
        ConflictVO v = new ConflictVO();
        v.conflict = false;
        return v;
    }

    public static ConflictVO conflict(String reason, Long scheduleId) {
        ConflictVO v = new ConflictVO();
        v.conflict = true;
        v.reason = reason;
        v.conflictingScheduleId = scheduleId;
        return v;
    }
}
