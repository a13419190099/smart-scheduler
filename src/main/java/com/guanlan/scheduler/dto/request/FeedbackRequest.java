package com.guanlan.scheduler.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** 回答反馈请求。 */
@Data
public class FeedbackRequest {
    @NotNull(message = "answerId 不能为空")
    private String answerId;
    @NotNull(message = "helpful 不能为空")
    private Boolean helpful;
    private String reason;
}
