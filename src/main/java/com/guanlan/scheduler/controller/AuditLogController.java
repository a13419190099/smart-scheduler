package com.guanlan.scheduler.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.guanlan.scheduler.common.Result;
import com.guanlan.scheduler.entity.AuditLog;
import com.guanlan.scheduler.mapper.AuditLogMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** 审计日志查询：分页 + 按操作人/时间过滤。 */
@Tag(name = "审计日志", description = "操作留痕查询")
@RestController
@RequestMapping("/api/audit-logs")
@RequiredArgsConstructor
class AuditLogController {

    private final AuditLogService service;

    @Operation(summary = "审计日志列表")
    @GetMapping
    public Result<Page<AuditLog>> list(@RequestParam(defaultValue = "1") Integer page,
                                       @RequestParam(defaultValue = "10") Integer size,
                                       @RequestParam(required = false) Long operatorId,
                                       @RequestParam(required = false) String startTime,
                                       @RequestParam(required = false) String endTime) {
        return Result.ok(service.query(page, size, operatorId, startTime, endTime));
    }

    @Operation(summary = "审计日志详情")
    @GetMapping("/{id}")
    public Result<AuditLog> get(@PathVariable Long id) {
        return Result.ok(service.getById(id));
    }

    @Service
    static class AuditLogService extends ServiceImpl<AuditLogMapper, AuditLog> {
        private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

        public Page<AuditLog> query(Integer page, Integer size, Long operatorId,
                                    String startTime, String endTime) {
            LambdaQueryWrapper<AuditLog> qw = new LambdaQueryWrapper<>();
            if (operatorId != null) qw.eq(AuditLog::getOperatorId, operatorId);
            if (startTime != null && !startTime.isBlank()) {
                qw.ge(AuditLog::getCreatedAt, LocalDateTime.parse(startTime.substring(0, 19), FMT));
            }
            if (endTime != null && !endTime.isBlank()) {
                qw.le(AuditLog::getCreatedAt, LocalDateTime.parse(endTime.substring(0, 19), FMT));
            }
            qw.orderByDesc(AuditLog::getCreatedAt);
            return super.page(new Page<>(page, size), qw);
        }
    }
}
