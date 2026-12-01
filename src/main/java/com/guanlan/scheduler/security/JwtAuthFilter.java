package com.guanlan.scheduler.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.guanlan.scheduler.common.Result;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/** JWT 请求过滤器：每次请求解析 Bearer token，注入认证上下文。 */
@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;
    private final ObjectMapper objectMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7);
            try {
                Claims claims = jwtUtil.parse(token);
                // refresh token 只能换 access token，绝不能当访问令牌用（否则泄露 = 7 天后门）。
                // 校验放在已解析的 claims 上，避免调用 isAccessTokenValid() 造成二次解析。
                if (!"access".equals(claims.get("type", String.class))) {
                    throw new IllegalArgumentException("令牌类型不是 access");
                }
                String role = claims.get("role", String.class);
                Long userId = Long.valueOf(claims.getSubject());

                //  Spring Security 权限上下文
                var auth = new UsernamePasswordAuthenticationToken(
                        claims.get("username", String.class), null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + (role == null ? "USER" : role))));
                SecurityContextHolder.getContext().setAuthentication(auth);

                // 业务层用户上下文（审计日志的 operatorId 等）
                UserContext.CurrentUser cu = new UserContext.CurrentUser();
                cu.setUserId(userId);
                cu.setUsername(claims.get("username", String.class));
                cu.setRoleCode(role);
                UserContext.set(cu);
            } catch (Exception e) {
                // token 无效：不抛 500，返回统一 401 结构；放行给 Security 的入口点处理更干净，
                // 但这里直接回响应，避免无效 token 被当成匿名访问。
                SecurityContextHolder.clearContext();
                UserContext.clear();
                response.setStatus(401);
                response.setContentType("application/json;charset=UTF-8");
                objectMapper.writeValue(response.getWriter(), Result.fail(401, "登录已过期或令牌无效"));
                return;
            }
        }
        try {
            chain.doFilter(request, response);
        } finally {
            // 请求结束必须清理，否则线程复用时会串用户
            SecurityContextHolder.clearContext();
            UserContext.clear();
        }
    }
}
