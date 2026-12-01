package com.guanlan.scheduler.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.guanlan.scheduler.common.Result;
import com.guanlan.scheduler.entity.ConstraintRule;
import com.guanlan.scheduler.service.ConstraintRuleService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 约束规则基础 CRUD。改规则只改表，不改排课代码。 */
@RestController
@RequestMapping("/api/constraints")
@RequiredArgsConstructor
public class ConstraintController {
    private final ConstraintRuleService service;

    @GetMapping
    public Result<Page<ConstraintRule>> list(@RequestParam(defaultValue = "1") Integer page,
                                             @RequestParam(defaultValue = "10") Integer size) {
        return Result.ok(service.page(new Page<>(page, size)));
    }

    @GetMapping("/{id}")
    public Result<ConstraintRule> get(@PathVariable Long id) {
        return Result.ok(service.getById(id));
    }

    @PostMapping
    public Result<Long> create(@RequestBody ConstraintRule entity) {
        entity.setId(null);
        service.save(entity);
        return Result.ok(entity.getId());
    }

    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @RequestBody ConstraintRule entity) {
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
