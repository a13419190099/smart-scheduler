package com.guanlan.scheduler.common;

import lombok.Data;

/**
 * 统一接口响应包装。
 *
 * <p>为什么需要：前端只认一种结构 {code, message, data}，
 * 成功和失败不会各写一套解析逻辑。</p>
 */
@Data
public class Result<T> {
    private int code;
    private String message;
    private T data;

    public static <T> Result<T> ok(T data) {
        Result<T> r = new Result<>();
        r.code = 0;
        r.message = "ok";
        r.data = data;
        return r;
    }

    public static <T> Result<T> ok() {
        return ok(null);
    }

    public static <T> Result<T> fail(int code, String message) {
        Result<T> r = new Result<>();
        r.code = code;
        r.message = message;
        return r;
    }
}
