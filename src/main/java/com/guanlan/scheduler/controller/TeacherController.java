package com.guanlan.scheduler.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.guanlan.scheduler.common.Result;
import com.guanlan.scheduler.entity.Teacher;
import com.guanlan.scheduler.service.TeacherService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 教师基础 CRUD。 */
@RestController
@RequestMapping("/api/teachers")
@RequiredArgsConstructor
public class TeacherController {
    private final TeacherService service;

    @GetMapping
    public Result<Page<Teacher>> list(@RequestParam(defaultValue = "1") Integer page,
                                      @RequestParam(defaultValue = "10") Integer size,
                                      @RequestParam(required = false) String department) {
        LambdaQueryWrapper<Teacher> qw = Wrappers.lambdaQuery();
        if (department != null && !department.isBlank()) {
            qw.eq(Teacher::getDepartment, department);
        }
        return Result.ok(service.page(new Page<>(page, size), qw));
    }

    @GetMapping("/{id}")
    public Result<Teacher> get(@PathVariable Long id) {
        return Result.ok(service.getById(id));
    }

    @PostMapping
    public Result<Long> create(@RequestBody Teacher entity) {
        entity.setId(null);
        service.save(entity);
        return Result.ok(entity.getId());
    }

    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @RequestBody Teacher entity) {
        entity.setId(id);
        service.updateById(entity);
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        service.removeById(id);
        return Result.ok();
    }
}
