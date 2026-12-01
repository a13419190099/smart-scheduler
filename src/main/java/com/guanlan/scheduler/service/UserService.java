package com.guanlan.scheduler.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.guanlan.scheduler.common.BizException;
import com.guanlan.scheduler.entity.SysUser;
import com.guanlan.scheduler.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** 用户管理：新增/改密码时密码哈希加密，删除时保护管理员账号。 */
@Service
@RequiredArgsConstructor
public class UserService extends ServiceImpl<UserMapper, SysUser> {

    private final BCryptPasswordEncoder passwordEncoder;

    public Page<SysUser> page(String keyword, Integer page, Integer size) {
        LambdaQueryWrapper<SysUser> qw = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            qw.like(SysUser::getUsername, keyword).or().like(SysUser::getRealName, keyword);
        }
        qw.orderByDesc(SysUser::getCreatedAt);
        return super.page(new Page<>(page, size), qw);
    }

    public Long create(SysUser user, String rawPassword) {
        if (!StringUtils.hasText(rawPassword)) throw new BizException(400, "密码不能为空");
        if (baseMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, user.getUsername())) != null) {
            throw new BizException(409, "用户名已存在");
        }
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setId(null);
        baseMapper.insert(user);
        return user.getId();
    }

    public void changePassword(Long id, String newPassword) {
        if (!StringUtils.hasText(newPassword)) throw new BizException(400, "新密码不能为空");
        SysUser user = baseMapper.selectById(id);
        if (user == null) throw new BizException(404, "用户不存在");
        SysUser update = new SysUser();
        update.setId(id);
        update.setPasswordHash(passwordEncoder.encode(newPassword));
        baseMapper.updateById(update);
    }

    /** 保护内置 admin 账号不被删，避免系统无人可登录。 */
    public void deleteUser(Long id) {
        SysUser user = baseMapper.selectById(id);
        if (user == null) return;
        if ("admin".equals(user.getUsername())) throw new BizException(409, "内置管理员账号不允许删除");
        baseMapper.deleteById(id);
    }
}
