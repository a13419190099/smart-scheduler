package com.guanlan.scheduler.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 角色。 */
@Data
@TableName("role")
public class Role {
    private Long id;
    private String roleName;
    private String code;
    private String description;
    private LocalDateTime createdAt;
}
