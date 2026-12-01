package com.guanlan.scheduler.dto.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 确认落库入参。 */
@Data
public class ConfirmRequest {
    @NotBlank(message = "previewId 不能为空")
    private String previewId;
}
