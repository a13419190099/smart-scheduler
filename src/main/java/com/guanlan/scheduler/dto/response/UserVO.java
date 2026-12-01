package com.guanlan.scheduler.dto.response;

import lombok.Data;

/** 用户视图：不含密码哈希。 */
@Data
public class UserVO {
    private Long id;
    private String username;
    private String realName;
    private Long roleId;
    private String roleCode;
    private String roleName;
    private String status;
}
