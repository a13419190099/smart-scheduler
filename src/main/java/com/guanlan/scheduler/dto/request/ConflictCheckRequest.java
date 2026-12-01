package com.guanlan.scheduler.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** 落位前冲突预检的入参。excludeScheduleId 用于微调时排除自己。 */
@Data
public class ConflictCheckRequest {
    @NotNull private Long termId;
    @NotNull private Long teacherId;
    @NotNull private Long classroomId;
    @NotNull private Integer weekDay;
    @NotNull private Integer startSlot;
    @NotNull private Integer endSlot;
    @NotNull private Integer weekStart;
    @NotNull private Integer weekEnd;
    private Long excludeScheduleId;
}
