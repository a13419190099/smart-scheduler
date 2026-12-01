package com.guanlan.scheduler.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 教师。status 非 ACTIVE 时不可排课（R5）。 */
@Data
@TableName("teacher")
public class Teacher {
    private Long id;
    private Long userId;
    private String name;
    private String department;
    private String title;
    private String status;
    private LocalDateTime createdAt;
}
