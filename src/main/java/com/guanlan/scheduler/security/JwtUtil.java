package com.guanlan.scheduler.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Date;
import java.util.Map;

/**
 * JWT 令牌工具：登录时签发，请求时校验。
 *
 * <p>JWT = 登录后发的加密「电子通行证」，服务端不存 session，每次请求带上来即可证明身份。
 * 密钥从配置读，可用环境变量 JWT_SECRET 覆盖，不硬编码。</p>
 */
@Component
public class JwtUtil {

    private final SecretKey key;
    private final long accessMinutes;
    private final long refreshDays;

    public JwtUtil(@Value("${jwt.secret}") String secret,
                   @Value("${jwt.access-token-expire-minutes}") long accessMinutes,
                   @Value("${jwt.refresh-token-expire-days}") long refreshDays) {
        // HS256 要求密钥至少 32 字节；短密钥直接启动失败，避免留下安全隐患。
        this.key = Keys.hmacShaKeyFor(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        this.accessMinutes = accessMinutes;
        this.refreshDays = refreshDays;
    }

    /** 签发访问令牌（短期）。 */
    public String generateAccessToken(Long userId, String username, String roleCode) {
        return generate(userId, username, roleCode, accessMinutes * 60 * 1000, "access");
    }

    /** 签发刷新令牌（长期，仅用于换 access token）。 */
    public String generateRefreshToken(Long userId, String username) {
        return generate(userId, username, null, refreshDays * 24 * 60 * 60 * 1000, "refresh");
    }

    private String generate(Long userId, String username, String roleCode, long ttlMs, String type) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claims(Map.of(
                        "username", username,
                        "role", roleCode == null ? "" : roleCode,
                        "type", type))
                .issuedAt(new Date(now))
                .expiration(new Date(now + ttlMs))
                .signWith(key)
                .compact();
    }

    /** 解析并校验令牌，返回 claims；签名错或过期抛异常。 */
    public Claims parse(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /** 校验是否为 access 类型且未过期。 */
    public boolean isAccessTokenValid(String token) {
        try {
            Claims c = parse(token);
            return "access".equals(c.get("type", String.class))
                    && c.getExpiration().after(new Date());
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isRefreshTokenValid(String token) {
        try {
            Claims c = parse(token);
            return "refresh".equals(c.get("type", String.class));
        } catch (Exception e) {
            return false;
        }
    }
}
