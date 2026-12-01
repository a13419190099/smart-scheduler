package com.guanlan.scheduler.controller;

import com.guanlan.scheduler.common.Result;
import com.guanlan.scheduler.dto.request.AskRequest;
import com.guanlan.scheduler.dto.request.FeedbackRequest;
import com.guanlan.scheduler.dto.response.AnswerVO;
import com.guanlan.scheduler.dto.response.HealthVO;
import com.guanlan.scheduler.service.AiService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** AI 排课规则问答接口。 */
@Tag(name = "AI 问答", description = "排课规章 RAG 智能问答")
@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiController {

    private final AiService aiService;

    @Operation(summary = "规则问答")
    @PostMapping("/ask")
    public Result<AnswerVO> ask(@Valid @RequestBody AskRequest req) {
        return Result.ok(aiService.ask(req));
    }

    @Operation(summary = "健康检查")
    @GetMapping("/health")
    public Result<HealthVO> health() {
        return Result.ok(aiService.health());
    }

    @Operation(summary = "回答反馈")
    @PostMapping("/feedback")
    public Result<Void> feedback(@Valid @RequestBody FeedbackRequest req) {
        aiService.feedback(req.getAnswerId(), req.getHelpful(), req.getReason());
        return Result.ok();
    }
}
