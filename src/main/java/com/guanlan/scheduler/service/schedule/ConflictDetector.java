package com.guanlan.scheduler.service.schedule;

import com.guanlan.scheduler.service.schedule.model.ScheduleModels.CourseInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Placement;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.RoomInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.RuleInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Session;
import com.guanlan.scheduler.service.schedule.model.WeekSpan;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 硬规则 R1–R8 与软规则 R10–R13 的唯一判定入口。
 *
 * <p>把规则收敛到一个类，是为了让"贪心打分"和"回溯 fits 判定"共用同一套逻辑，
 * 避免两处实现不一致导致回溯找到的解其实违规。</p>
 */
public class ConflictDetector {

    private final List<RoomInput> rooms;
    private final List<RuleInput> rules;
    private final int teacherDailyLimit;

    public ConflictDetector(List<RoomInput> rooms, List<RuleInput> rules) {
        this(rooms, rules, 6);
    }

    public ConflictDetector(List<RoomInput> rooms, List<RuleInput> rules, int teacherDailyLimit) {
        this.rooms = rooms;
        this.rules = rules;
        this.teacherDailyLimit = teacherDailyLimit;
    }

    /**
     * 类型严格匹配 + 容量足够（R3/R4），并按容量升序返回——best-fit：
     * 小教室优先，把大教室留给人数多的课。
     */
    public List<RoomInput> candidateRooms(CourseInput c) {
        return rooms.stream()
                .filter(r -> r.getType().equals(c.getRoomType()))
                .filter(r -> r.getCapacity() >= c.getStudentCount())
                .sorted(Comparator.comparingInt(RoomInput::getCapacity))
                .toList();
    }

    /** 硬规则全套。返回 false 即不可落位。 */
    public boolean hardRulesPass(CourseInput c, Placement p, OccupancyIndex idx) {
        // R1 教师时间冲突 / R2 教室时间冲突：三维同时成立才算撞场
        if (!idx.teacherFree(c.getTeacherId(), p.getWeekDay(), p.slot(), p.getWeeks())) return false;
        if (!idx.roomFree(p.getRoomId(), p.getWeekDay(), p.slot(), p.getWeeks())) return false;
        // R3 容量 / R4 类型：再独立校验一次，防止调用方绕过 candidateRooms
        RoomInput room = roomById(p.getRoomId());
        if (room == null) return false;
        if (room.getCapacity() < c.getStudentCount()) return false;
        if (!room.getType().equals(c.getRoomType())) return false;
        // R8 配置硬约束（到校日 / 不可用日）
        return configuredRulesPass(c.getTeacherId(), p.getRoomId(), p.getWeekDay());
    }

    /** 软规则打分，越小越好。R11 依赖兄弟课次，只能动态算。 */
    public int softScore(CourseInput c, Placement p, List<Placement> placedSameCourse, OccupancyIndex idx) {
        int score = 0;
        if (p.getWeekDay() >= 6) score += 1000;                                   // R10 周末
        if (placedSameCourse.stream().anyMatch(x -> x.getWeekDay() == p.getWeekDay())) {
            score += 50;                                                           // R11 同课同天
        }
        if (idx.teacherLoadOnDay(c.getTeacherId(), p.getWeekDay(), p.getWeeks()) >= teacherDailyLimit) {
            score += 80;                                                           // R12 当日超量
        }
        if (p.getStartSlot() >= 9) score += 30;                                    // R13 傍晚
        return score;
    }

    /**
     * 回溯候选的静态分：只含 R10/R13，不含 R11。
     * R11 依赖兄弟课次落位，把它放进静态排序会让候选顺序随搜索路径变化，破坏确定性。
     */
    public int staticScore(Placement p) {
        return (p.getWeekDay() >= 6 ? 1000 : 0) + (p.getStartSlot() >= 9 ? 30 : 0);
    }

    /** 失败归因：枚举该课次全部候选，统计被哪条硬规则挡住。 */
    public Map<String, Integer> explain(CourseInput c, Session session, OccupancyIndex idx, int slotsPerDay) {
        Map<String, Integer> counts = new HashMap<>();
        for (int day = 1; day <= 7; day++) {
            for (int start = 1; start + session.length() - 1 <= slotsPerDay; start++) {
                int end = start + session.length() - 1;
                for (RoomInput room : rooms) {
                    Placement p = new Placement(c.getId(), c.getTeacherId(), room.getId(),
                            day, start, end, c.getWeeks());
                    if (!room.getType().equals(c.getRoomType())) {
                        counts.merge("R4_教室类型不匹配", 1, Integer::sum);
                        continue;
                    }
                    if (room.getCapacity() < c.getStudentCount()) {
                        counts.merge("R3_容量不足", 1, Integer::sum);
                        continue;
                    }
                    if (!configuredRulesPass(c.getTeacherId(), room.getId(), day)) {
                        counts.merge("R8_配置硬约束", 1, Integer::sum);
                        continue;
                    }
                    if (!idx.teacherFree(c.getTeacherId(), day, p.slot(), c.getWeeks())) {
                        counts.merge("R1_教师时间冲突", 1, Integer::sum);
                        continue;
                    }
                    if (!idx.roomFree(room.getId(), day, p.slot(), c.getWeeks())) {
                        counts.merge("R2_教室时间冲突", 1, Integer::sum);
                    }
                }
            }
        }
        return counts;
    }

    private RoomInput roomById(Long id) {
        return rooms.stream().filter(r -> r.getId().equals(id)).findFirst().orElse(null);
    }

    /** R8：TEACHER_ONLY_AVAILABLE / TEACHER_UNAVAILABLE / ROOM_UNAVAILABLE。 */
    public boolean configuredRulesPass(Long teacherId, Long roomId, int day) {
        for (RuleInput r : rules) {
            Set<Integer> days = r.getWeekDays();
            if (days == null) continue;
            String type = r.getRuleType();
            if ("TEACHER_ONLY_AVAILABLE".equals(type) && "TEACHER".equals(r.getTargetType())
                    && teacherId.equals(r.getTargetId()) && !days.contains(day)) {
                return false;
            }
            if ("TEACHER_UNAVAILABLE".equals(type) && "TEACHER".equals(r.getTargetType())
                    && teacherId.equals(r.getTargetId()) && days.contains(day)) {
                return false;
            }
            if ("ROOM_UNAVAILABLE".equals(type) && "CLASSROOM".equals(r.getTargetType())
                    && roomId.equals(r.getTargetId()) && days.contains(day)) {
                return false;
            }
        }
        return true;
    }
}
