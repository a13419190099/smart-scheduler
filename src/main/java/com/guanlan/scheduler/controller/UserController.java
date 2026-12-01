package com.guanlan.scheduler.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.guanlan.scheduler.common.BizException;
import com.guanlan.scheduler.common.Result;
import com.guanlan.scheduler.entity.SysUser;
import com.guanlan.scheduler.security.UserContext;
import com.guanlan.scheduler.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 用户管理接口。创建时用请求体里的 password 字段传明文密码。 */
@Tag(name = "用户管理", description = "用户 CRUD 与密码管理")
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService service;

    @Operation(summary = "用户列表")
    @GetMapping
    public Result<Page<SysUser>> list(@RequestParam(defaultValue = "1") Integer page,
                                      @RequestParam(defaultValue = "10") Integer size,
                                      @RequestParam(required = false) String keyword) {
        return Result.ok(service.page(keyword, page, size));
    }

    @Operation(summary = "用户详情")
    @GetMapping("/{id}")
    public Result<SysUser> get(@PathVariable Long id) {
        return Result.ok(service.getById(id));
    }

    @Operation(summary = "新建用户")
    @PostMapping
    public Result<Long> create(@RequestBody Map<String, String> body) {
        String username = body.get("username");
        if (username == null || username.isBlank()) throw new BizException(400, "用户名不能为空");
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setRealName(body.get("realName"));
        String roleId = body.get("roleId");
        if (roleId != null && !roleId.isBlank()) user.setRoleId(Long.valueOf(roleId));
        user.setStatus("ACTIVE");
        return Result.ok(service.create(user, body.get("password")));
    }

    @Operation(summary = "修改用户")
    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @RequestBody SysUser body) {
        SysUser existing = service.getById(id);
        if (existing == null) throw new BizException(404, "用户不存在");
        body.setId(id);
        body.setPasswordHash(null);  // 不允许通过此接口改密码，走专用接口
        service.updateById(body);
        return Result.ok();
    }

    @Operation(summary = "删除用户")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        service.deleteUser(id);
        return Result.ok();
    }

    /** 仅本人或 ADMIN 可改密码；这里简化为认证用户可改自己，ADMIN 可改任意。 */
    @Operation(summary = "修改密码")
    @PutMapping("/{id}/password")
    public Result<Void> changePassword(@PathVariable Long id, @RequestBody Map<String, String> body) {
        UserContext.CurrentUser cu = UserContext.get();
        boolean isAdmin = cu != null && "ADMIN".equals(cu.getRoleCode());
        if (cu == null || (!isAdmin && !id.equals(cu.getUserId()))) {
            throw new BizException(403, "只能修改自己的密码");
        }
        service.changePassword(id, body.get("newPassword"));
        return Result.ok();
    }
}
