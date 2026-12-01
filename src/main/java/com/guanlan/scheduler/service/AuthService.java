package com.guanlan.scheduler.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guanlan.scheduler.common.BizException;
import com.guanlan.scheduler.dto.request.LoginRequest;
import com.guanlan.scheduler.dto.request.RefreshRequest;
import com.guanlan.scheduler.dto.response.TokenVO;
import com.guanlan.scheduler.dto.response.UserVO;
import com.guanlan.scheduler.entity.Role;
import com.guanlan.scheduler.entity.SysUser;
import com.guanlan.scheduler.mapper.RoleMapper;
import com.guanlan.scheduler.mapper.UserMapper;
import com.guanlan.scheduler.security.JwtUtil;
import com.guanlan.scheduler.security.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

/** 认证服务：登录、刷新、当前用户。 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserMapper userMapper;
    private final RoleMapper roleMapper;
    private final JwtUtil jwtUtil;
    private final BCryptPasswordEncoder passwordEncoder;

    public TokenVO login(LoginRequest req) {
        SysUser user = userMapper.selectOne(
                Wrappers.<SysUser>lambdaQuery().eq(SysUser::getUsername, req.getUsername()));
        if (user == null) throw new BizException(401, "用户名或密码错误");

        // 演示数据兼容：库里初始 admin 是明文占位密码，首次登录时自动升级为 BCrypt。
        String stored = user.getPasswordHash();
        boolean passwordOk;
        if (stored != null && stored.startsWith("$2")) {
            passwordOk = passwordEncoder.matches(req.getPassword(), stored);
        } else {
            passwordOk = stored != null && stored.equals(req.getPassword());
            if (passwordOk) {
                SysUser update = new SysUser();
                update.setId(user.getId());
                update.setPasswordHash(passwordEncoder.encode(req.getPassword()));
                userMapper.updateById(update);
            }
        }
        if (!passwordOk) throw new BizException(401, "用户名或密码错误");
        if (!"ACTIVE".equals(user.getStatus())) throw new BizException(403, "账号已禁用");

        Role role = user.getRoleId() == null ? null : roleMapper.selectById(user.getRoleId());
        String roleCode = role == null ? "USER" : role.getCode();
        String access = jwtUtil.generateAccessToken(user.getId(), user.getUsername(), roleCode);
        String refresh = jwtUtil.generateRefreshToken(user.getId(), user.getUsername());

        TokenVO vo = new TokenVO();
        vo.setAccessToken(access);
        vo.setRefreshToken(refresh);
        vo.setExpiresIn(120L * 60);
        vo.setUser(toUserVO(user, role));
        return vo;
    }

    public TokenVO refresh(RefreshRequest req) {
        if (!jwtUtil.isRefreshTokenValid(req.getRefreshToken())) {
            throw new BizException(401, "refreshToken 无效");
        }
        var claims = jwtUtil.parse(req.getRefreshToken());
        Long userId = Long.valueOf(claims.getSubject());
        SysUser user = userMapper.selectById(userId);
        if (user == null || !"ACTIVE".equals(user.getStatus())) {
            throw new BizException(401, "账号不存在或已禁用");
        }
        Role role = user.getRoleId() == null ? null : roleMapper.selectById(user.getRoleId());
        String roleCode = role == null ? "USER" : role.getCode();
        TokenVO vo = new TokenVO();
        vo.setAccessToken(jwtUtil.generateAccessToken(user.getId(), user.getUsername(), roleCode));
        vo.setRefreshToken(jwtUtil.generateRefreshToken(user.getId(), user.getUsername()));
        vo.setExpiresIn(120L * 60);
        vo.setUser(toUserVO(user, role));
        return vo;
    }

    /** 当前用户：从 JWT 上下文取 id 再查库，保证信息是最新的。 */
    public UserVO current() {
        UserContext.CurrentUser cu = UserContext.get();
        if (cu == null) throw new BizException(401, "未登录");
        SysUser user = userMapper.selectById(cu.getUserId());
        if (user == null) throw new BizException(404, "用户不存在");
        Role role = user.getRoleId() == null ? null : roleMapper.selectById(user.getRoleId());
        return toUserVO(user, role);
    }

    /** 退出登录：JWT 无状态，服务端无需存黑名单；前端清 token 即可。 */
    public void logout() {
        // JWT 无状态，这里仅作为语义接口；真实生产可加 token 黑名单（Redis）。
    }

    private UserVO toUserVO(SysUser user, Role role) {
        UserVO vo = new UserVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setRealName(user.getRealName());
        vo.setRoleId(user.getRoleId());
        vo.setRoleCode(role == null ? null : role.getCode());
        vo.setRoleName(role == null ? null : role.getRoleName());
        vo.setStatus(user.getStatus());
        return vo;
    }
}
