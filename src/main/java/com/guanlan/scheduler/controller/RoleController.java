package com.guanlan.scheduler.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.guanlan.scheduler.common.BizException;
import com.guanlan.scheduler.common.Result;
import com.guanlan.scheduler.entity.Role;
import com.guanlan.scheduler.entity.SysUser;
import com.guanlan.scheduler.mapper.RoleMapper;
import com.guanlan.scheduler.mapper.UserMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 角色管理：删除时若有用户引用则返回 409（定稿要求）。 */
@Tag(name = "角色管理", description = "角色 CRUD")
@RestController
@RequestMapping("/api/roles")
@RequiredArgsConstructor
class RoleController {

    private final RoleService service;

    @Operation(summary = "角色列表")
    @GetMapping
    public Result<List<Role>> list() {
        return Result.ok(service.list());
    }

    @Operation(summary = "新建角色")
    @PostMapping
    public Result<Long> create(@RequestBody Role role) {
        role.setId(null);
        service.save(role);
        return Result.ok(role.getId());
    }

    @Operation(summary = "修改角色")
    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @RequestBody Role role) {
        role.setId(id);
        service.updateById(role);
        return Result.ok();
    }

    @Operation(summary = "删除角色")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        service.deleteRole(id);
        return Result.ok();
    }

    @Service
    @RequiredArgsConstructor
    static class RoleService extends ServiceImpl<RoleMapper, Role> {
        private final UserMapper userMapper;

        public void deleteRole(Long id) {
            Long count = userMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                    .eq(SysUser::getRoleId, id));
            if (count != null && count > 0) {
                throw new BizException(409, "该角色下有 " + count + " 个用户，请先迁移用户再删除");
            }
            removeById(id);
        }
    }
}
