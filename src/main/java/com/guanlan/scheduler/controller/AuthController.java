package com.guanlan.scheduler.controller;

import com.guanlan.scheduler.common.Result;
import com.guanlan.scheduler.dto.request.LoginRequest;
import com.guanlan.scheduler.dto.request.RefreshRequest;
import com.guanlan.scheduler.dto.response.TokenVO;
import com.guanlan.scheduler.dto.response.UserVO;
import com.guanlan.scheduler.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 认证接口：登录、刷新、当前用户、退出。 */
@Tag(name = "认证", description = "登录与令牌管理")
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @Operation(summary = "登录")
    @PostMapping("/login")
    public Result<TokenVO> login(@Valid @RequestBody LoginRequest req) {
        return Result.ok(authService.login(req));
    }

    @Operation(summary = "刷新令牌")
    @PostMapping("/refresh")
    public Result<TokenVO> refresh(@Valid @RequestBody RefreshRequest req) {
        return Result.ok(authService.refresh(req));
    }

    @Operation(summary = "当前用户")
    @GetMapping("/current")
    public Result<UserVO> current() {
        return Result.ok(authService.current());
    }

    @Operation(summary = "退出登录")
    @PostMapping("/logout")
    public Result<Void> logout() {
        authService.logout();
        return Result.ok();
    }
}
