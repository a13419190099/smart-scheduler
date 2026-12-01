package com.guanlan.scheduler.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 教室。status 非 ACTIVE 时不可排课（R6）。 */
@Data
@TableName("classroom")
public class Classroom {
    private Long id;
    private String roomNo;
    private String building;
    private Integer capacity;
    private String type;
    private String status;
    private LocalDateTime createdAt;
}
