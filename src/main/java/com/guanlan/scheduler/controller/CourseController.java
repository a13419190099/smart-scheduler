package com.guanlan.scheduler.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.guanlan.scheduler.common.Result;
import com.guanlan.scheduler.entity.Course;
import com.guanlan.scheduler.service.CourseService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 课程基础 CRUD。 */
@RestController
@RequestMapping("/api/courses")
@RequiredArgsConstructor
public class CourseController {
    private final CourseService service;

    @GetMapping
    public Result<Page<Course>> list(@RequestParam(defaultValue = "1") Integer page,
                                     @RequestParam(defaultValue = "10") Integer size,
                                     @RequestParam(required = false) String keyword) {
        LambdaQueryWrapper<Course> qw = Wrappers.lambdaQuery();
        if (keyword != null && !keyword.isBlank()) {
            qw.like(Course::getCourseName, keyword).or().like(Course::getCourseCode, keyword);
        }
        return Result.ok(service.page(new Page<>(page, size), qw));
    }

    @GetMapping("/{id}")
    public Result<Course> get(@PathVariable Long id) {
        return Result.ok(service.getById(id));
    }

    @PostMapping
    public Result<Long> create(@RequestBody Course entity) {
        entity.setId(null);
        service.save(entity);
        return Result.ok(entity.getId());
    }

    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @RequestBody Course entity) {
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
