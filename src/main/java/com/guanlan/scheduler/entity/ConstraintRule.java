package com.guanlan.scheduler.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 约束规则。enabled=1 且 ruleType 属于硬约束时参与排课判定（R8）。 */
@Data
@TableName("constraint_rule")
public class ConstraintRule {
    private Long id;
    private String ruleType;
    private String targetType;
    private Long targetId;
    private String ruleJson;
    private Integer priority;
    private Integer enabled;
    private LocalDateTime updatedAt;
}
