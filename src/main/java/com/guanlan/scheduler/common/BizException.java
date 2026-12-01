package com.guanlan.scheduler.common;

import lombok.Getter;

/**
 * 业务异常：把"可预期的失败"（冲突、参数错、预览过期）从底层抛到统一处理器。
 * 好处是业务代码不用到处 return null 或手写错误响应。
 */
@Getter
public class BizException extends RuntimeException {
    private final int code;

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    public BizException(String message) {
        this(400, message);
    }
}
