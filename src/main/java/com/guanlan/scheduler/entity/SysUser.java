package com.guanlan.scheduler.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 用户。类名避开 Java 关键字 user 的语境，表名仍为 user。 */
@Data
@TableName("user")
public class SysUser {
    private Long id;
    private String username;
    private String passwordHash;
    private String realName;
    private Long roleId;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
