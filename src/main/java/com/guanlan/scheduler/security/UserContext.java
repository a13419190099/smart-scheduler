package com.guanlan.scheduler.security;

import lombok.Data;

/** 当前请求的用户上下文，基于 ThreadLocal，请求结束必须 clear。 */
public final class UserContext {

    private UserContext() {}

    private static final ThreadLocal<CurrentUser> HOLDER = new ThreadLocal<>();

    @Data
    public static class CurrentUser {
        private Long userId;
        private String username;
        private String roleCode;
    }

    public static void set(CurrentUser user) { HOLDER.set(user); }
    public static CurrentUser get() { return HOLDER.get(); }
    public static void clear() { HOLDER.remove(); }
}
