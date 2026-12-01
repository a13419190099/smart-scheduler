package com.guanlan.scheduler.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 排课条目。version 用于手动微调的乐观锁。 */
@Data
@TableName("schedule")
public class Schedule {
    private Long id;
    private Long termId;
    private Long courseId;
    private Long teacherId;
    private Long classroomId;
    private Integer weekDay;
    private Integer startSlot;
    private Integer endSlot;
    private Integer weekStart;
    private Integer weekEnd;
    private String status;
    private Integer version;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
