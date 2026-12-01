package com.guanlan.scheduler.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.guanlan.scheduler.common.Result;
import com.guanlan.scheduler.entity.Classroom;
import com.guanlan.scheduler.service.ClassroomService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 教室基础 CRUD。 */
@RestController
@RequestMapping("/api/classrooms")
@RequiredArgsConstructor
public class ClassroomController {
    private final ClassroomService service;

    @GetMapping
    public Result<Page<Classroom>> list(@RequestParam(defaultValue = "1") Integer page,
                                        @RequestParam(defaultValue = "10") Integer size,
                                        @RequestParam(required = false) String type) {
        LambdaQueryWrapper<Classroom> qw = Wrappers.lambdaQuery();
        if (type != null && !type.isBlank()) {
            qw.eq(Classroom::getType, type);
        }
        return Result.ok(service.page(new Page<>(page, size), qw));
    }

    @GetMapping("/{id}")
    public Result<Classroom> get(@PathVariable Long id) {
        return Result.ok(service.getById(id));
    }

    @PostMapping
    public Result<Long> create(@RequestBody Classroom entity) {
        entity.setId(null);
        service.save(entity);
        return Result.ok(entity.getId());
    }

    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @RequestBody Classroom entity) {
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
