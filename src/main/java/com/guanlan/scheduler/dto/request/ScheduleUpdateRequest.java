package com.guanlan.scheduler.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 手动微调排课的入参：支持局部更新，缺省字段保持数据库原值。
 * version 必填（乐观锁令牌）；其余字段可选，Service 层用原值兜底防止拆箱 NPE。
 */
@Data
public class ScheduleUpdateRequest {
    private Long teacherId;
    private Long classroomId;
    private Integer weekDay;
    private Integer startSlot;
    private Integer endSlot;
    private Integer weekStart;
    private Integer weekEnd;
    @NotNull(message = "version 不能为空")
    private Integer version;
}
