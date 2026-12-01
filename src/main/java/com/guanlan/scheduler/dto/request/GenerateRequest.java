package com.guanlan.scheduler.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** 生成课表预览的入参。 */
@Data
public class GenerateRequest {
    @NotNull(message = "termId 不能为空")
    private Long termId;

    /** 每天节数，文档走查用 4，业务默认 12。 */
    private Integer slotsPerDay = 12;

    /** 策略标识，预留给后续扩展；当前固定为贪心+回溯。 */
    private String strategy = "GREEDY_BACKTRACK";
}
