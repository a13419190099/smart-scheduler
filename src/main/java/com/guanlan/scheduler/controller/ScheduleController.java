package com.guanlan.scheduler.controller;

import com.guanlan.scheduler.common.Result;
import com.guanlan.scheduler.dto.request.ConflictCheckRequest;
import com.guanlan.scheduler.dto.request.ConfirmRequest;
import com.guanlan.scheduler.dto.request.GenerateRequest;
import com.guanlan.scheduler.dto.request.ScheduleUpdateRequest;
import com.guanlan.scheduler.dto.response.ConflictVO;
import com.guanlan.scheduler.dto.response.SchedulePreviewVO;
import com.guanlan.scheduler.dto.response.ScheduleVO;
import com.guanlan.scheduler.service.ScheduleService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 排课接口：生成预览 / 确认落库 / 微调 / 查询 / 冲突预检。 */
@RestController
@RequestMapping("/api/schedules")
@RequiredArgsConstructor
public class ScheduleController {

    private final ScheduleService service;

    /** 生成预览，不写 schedule 表。 */
    @PostMapping("/generate")
    public Result<SchedulePreviewVO> generate(@Valid @RequestBody GenerateRequest req) {
        return Result.ok(service.generate(req));
    }

    /** 带 previewId 确认，单事务批量落库；重复确认返回 409。 */
    @PostMapping("/confirm")
    public Result<Void> confirm(@Valid @RequestBody ConfirmRequest req) {
        service.confirm(req.getPreviewId());
        return Result.ok();
    }

    /** 手动微调：先冲突检测，再 version 乐观锁。 */
    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody ScheduleUpdateRequest req) {
        service.update(id, req);
        return Result.ok();
    }

    /** 取消排课（保留历史，改状态）。 */
    @DeleteMapping("/{id}")
    public Result<Void> cancel(@PathVariable Long id) {
        service.cancel(id);
        return Result.ok();
    }

    @GetMapping
    public Result<List<ScheduleVO>> query(@RequestParam(required = false) Long termId,
                                          @RequestParam(required = false) Integer weekDay,
                                          @RequestParam(required = false) Long teacherId,
                                          @RequestParam(required = false) Long classroomId) {
        return Result.ok(service.query(termId, weekDay, teacherId, classroomId));
    }

    @GetMapping("/{id}")
    public Result<ScheduleVO> get(@PathVariable Long id) {
        return Result.ok(service.getById(id));
    }

    @GetMapping("/teacher/{teacherId}")
    public Result<List<ScheduleVO>> byTeacher(@PathVariable Long teacherId,
                                              @RequestParam(required = false) Long termId) {
        return Result.ok(service.query(termId, null, teacherId, null));
    }

    @GetMapping("/classroom/{classroomId}")
    public Result<List<ScheduleVO>> byClassroom(@PathVariable Long classroomId,
                                                @RequestParam(required = false) Long termId) {
        return Result.ok(service.query(termId, null, null, classroomId));
    }

    @PostMapping("/check-conflict")
    public Result<ConflictVO> checkConflict(@Valid @RequestBody ConflictCheckRequest req) {
        return Result.ok(service.checkConflict(req));
    }
}
