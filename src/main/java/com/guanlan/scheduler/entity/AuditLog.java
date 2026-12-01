package com.guanlan.scheduler.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 审计日志：generate 未落位课程、confirm、微调都记一笔。 */
@Data
@TableName("audit_log")
public class AuditLog {
    private Long id;
    private Long operatorId;
    private String operation;
    private String targetType;
    private Long targetId;
    private String detailJson;
    private LocalDateTime createdAt;
}
