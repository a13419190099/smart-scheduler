package com.guanlan.scheduler.service.schedule.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 排课算法的数据模型集合，集中在同一个文件里便于对照设计文档第 1 节。
 * 全部是纯内存对象，不依赖数据库，这样单元测试可以精确复现文档 8.1/8.2/8.3 场景。
 */
public final class ScheduleModels {

    private ScheduleModels() {}

    /** 节次区间，含两端。 */
    public record SlotInterval(int startSlot, int endSlot) {
        public boolean overlaps(SlotInterval other) {
            return startSlot <= other.endSlot && other.startSlot <= endSlot;
        }
    }

    /** 课程输入：由 Course 实体转换而来。 */
    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class CourseInput {
        private Long id;
        private Long teacherId;
        private int studentCount;
        private int weeklyHours;
        private String roomType;
        private WeekSpan weeks;
    }

    /** 教室输入：由 Classroom 实体转换而来。 */
    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class RoomInput {
        private Long id;
        private int capacity;
        private String type;
    }

    /**
     * 硬约束输入：由 constraint_rule 表转换而来。
     * weekDays 是解析 rule_json 后得到的星期集合。
     */
    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class RuleInput {
        private String ruleType;
        private String targetType;
        private Long targetId;
        private java.util.Set<Integer> weekDays;
    }

    /** 一个落位决策。 */
    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class Placement {
        private Long courseId;
        private Long teacherId;
        private Long roomId;
        private int weekDay;
        private int startSlot;
        private int endSlot;
        private WeekSpan weeks;

        public SlotInterval slot() { return new SlotInterval(startSlot, endSlot); }

        /** 候选去重用的紧凑键：同课次、同天、同节、同教室视为同一候选。 */
        public String candidateKey() {
            return weekDay + ":" + startSlot + ":" + endSlot + ":" + roomId;
        }
    }

    /** 课次：一门课按 2 节连堂拆分，余 1 节为单节。 */
    public record Session(Long courseId, int length) {}

    /** 未落位课次及其被拒原因统计，如 {"room":4,"R8":8}。 */
    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class UnplacedItem {
        private Long courseId;
        private int length;
        private Map<String, Integer> reasons = new HashMap<>();
    }

    /** 算法输出。success=false 时 draft 是贪心部分解，不写库。 */
    @Data
    public static class Result {
        private List<Placement> draft = new ArrayList<>();
        /** 与 sessions 同序；贪心未落位的会话为 null，供回溯作为候选第 0 位。 */
        private List<Session> sessions = new ArrayList<>();
        private List<Placement> greedySequence = new ArrayList<>();
        private List<UnplacedItem> unplaced = new ArrayList<>();
        private boolean success;
        /** DFS 把候选空间搜完仍无解（区别于预算超限）。 */
        private boolean exhausted;
        private boolean budgetExceeded;
        private int nodes;

        public void addUnplaced(Long courseId, int length, Map<String, Integer> reasons) {
            unplaced.add(new UnplacedItem(courseId, length, reasons));
        }
    }
}
