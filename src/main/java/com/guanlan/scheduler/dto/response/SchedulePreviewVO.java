package com.guanlan.scheduler.dto.response;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 生成预览结果。status 恒为 DRAFT：预览不写 schedule 表，
 * 只有 confirm 带 previewId 来才事务落库。
 */
@Data
public class SchedulePreviewVO {
    private String previewId;
    private String status = "DRAFT";
    private Long termId;
    private boolean success;
    /** 穷举搜完仍无解；true 时"无解"是已证明的。 */
    private boolean exhausted;
    /** 预算超限；true 时只是没搜完，不能下无解结论。 */
    private boolean budgetExceeded;
    private int nodes;
    private List<ScheduleVO> draft;
    private List<UnplacedVO> unplaced;

    @Data
    public static class UnplacedVO {
        private Long courseId;
        private String courseName;
        private int length;
        private Map<String, Integer> reasons;
    }
}
