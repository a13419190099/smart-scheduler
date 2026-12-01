package com.guanlan.scheduler;

import com.guanlan.scheduler.service.schedule.BacktrackScheduler;
import com.guanlan.scheduler.service.schedule.GreedyScheduler;
import com.guanlan.scheduler.service.schedule.SchedulerEngine;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.CourseInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Placement;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Result;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.RoomInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.RuleInput;
import com.guanlan.scheduler.service.schedule.model.WeekSpan;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** 复现《排课算法设计 v1》第 8 节三个走查场景 + 关键边界规则。 */
class SchedulerEngineTest {

    private final SchedulerEngine engine =
            new SchedulerEngine(new GreedyScheduler(), new BacktrackScheduler());

    private static CourseInput course(long id, long teacher, int students, int hours, String roomType) {
        return new CourseInput(id, teacher, students, hours, roomType, WeekSpan.of(1, 16));
    }

    private static RoomInput room(long id, int capacity, String type) {
        return new RoomInput(id, capacity, type);
    }

    private static RuleInput only(long teacherId, int day) {
        return new RuleInput("TEACHER_ONLY_AVAILABLE", "TEACHER", teacherId, Set.of(day));
    }

    private static Set<String> signature(List<Placement> placements) {
        return placements.stream()
                .map(p -> p.getCourseId() + "/" + p.getRoomId() + "/d" + p.getWeekDay()
                        + "/s" + p.getStartSlot() + "-" + p.getEndSlot())
                .collect(Collectors.toSet());
    }

    private static boolean hasConflict(List<Placement> ps) {
        for (int i = 0; i < ps.size(); i++) {
            for (int j = i + 1; j < ps.size(); j++) {
                Placement a = ps.get(i), b = ps.get(j);
                if (a.getWeekDay() == b.getWeekDay()
                        && a.getStartSlot() <= b.getEndSlot() && b.getStartSlot() <= a.getEndSlot()
                        && a.getWeeks().intersects(b.getWeeks())
                        && (a.getTeacherId().equals(b.getTeacherId()) || a.getRoomId().equals(b.getRoomId()))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 8.1 常规数据：贪心一次成功，不触发回溯。 */
    @Test
    void scenario81_greedySucceeds() {
        List<RoomInput> rooms = List.of(room(1, 30, "普通"), room(2, 120, "阶梯"), room(3, 40, "机房"));
        List<CourseInput> courses = List.of(
                course(1, 1, 60, 4, "阶梯"),
                course(2, 2, 35, 4, "机房"),
                course(3, 2, 30, 2, "普通"));

        Result r = engine.schedule(courses, rooms, List.of(), List.of(), 4);

        assertTrue(r.isSuccess());
        assertTrue(r.getUnplaced().isEmpty());
        assertEquals(0, r.getNodes());
        assertEquals(Set.of(
                "1/2/d1/s1-2", "1/2/d2/s1-2",
                "2/3/d1/s1-2", "2/3/d2/s1-2",
                "3/1/d1/s3-4"), signature(r.getDraft()));
        assertFalse(hasConflict(r.getDraft()));
    }

    /** 8.2 贪心失败 → 回溯救回，节点数与复演脚本一致（105）。 */
    @Test
    void scenario82_backtrackRescues() {
        List<RoomInput> rooms = List.of(room(1, 60, "普通"), room(2, 100, "阶梯"));
        List<CourseInput> courses = List.of(course(1, 1, 60, 4, "普通"), course(2, 2, 55, 4, "普通"));
        List<RuleInput> rules = List.of(only(2, 1));

        Result r = engine.schedule(courses, rooms, rules, List.of(), 4);

        assertTrue(r.isSuccess());
        assertEquals(105, r.getNodes(), "回溯节点数应与走查复演脚本实测值一致");
        assertEquals(Set.of(
                "1/1/d2/s1-2", "1/1/d2/s3-4",
                "2/1/d1/s1-2", "2/1/d1/s3-4"), signature(r.getDraft()));
        assertFalse(hasConflict(r.getDraft()));
    }

    /** 8.3 穷举证明无解：保留贪心部分解 + 冲突归因，不写库。 */
    @Test
    void scenario83_provedNoSolution() {
        List<RoomInput> rooms = List.of(room(1, 100, "普通"));
        List<CourseInput> courses = List.of(course(1, 1, 40, 4, "普通"), course(2, 2, 40, 4, "普通"));
        List<RuleInput> rules = List.of(only(1, 1), only(2, 1));

        Result r = engine.schedule(courses, rooms, rules, List.of(), 4);

        assertFalse(r.isSuccess());
        assertEquals(6, r.getNodes(), "候选空间应被完整搜完");
        assertTrue(r.isExhausted());
        assertFalse(r.isBudgetExceeded());
        assertEquals(2, r.getUnplaced().size());
        assertEquals(2, r.getDraft().size(), "贪心部分解保留");
        assertTrue(r.getUnplaced().get(0).getReasons().containsKey("R8_配置硬约束"));
    }

    /** 回归：库里已有课表时，回溯兜底也必须绕开，不能产出撞场的假成功预览。 */
    @Test
    void backtrackRespectsExistingPlacements() {
        List<RoomInput> rooms = List.of(room(1, 60, "普通"), room(2, 100, "阶梯"));
        List<CourseInput> courses = List.of(course(1, 1, 60, 4, "普通"), course(2, 2, 55, 4, "普通"));
        List<RuleInput> rules = List.of(only(2, 1));   // 制造贪心失败，强制进回溯

        // 库里已有 course2 在周一 1-2（T2 + 教室1），回溯必须避开这个时段。
        // slotsPerDay=6：周一还剩 3-4 / 5-6，course2 有可行解，才能验证「绕开」而非「无解」。
        Placement existing = new Placement(2L, 2L, 1L, 1, 1, 2, WeekSpan.of(1, 16));
        Result r = engine.schedule(courses, rooms, rules, List.of(existing), 6);

        assertTrue(r.isSuccess(), "回溯仍应找到可行解");
        boolean hitExisting = r.getDraft().stream().anyMatch(p ->
                p.getWeekDay() == 1 && p.getStartSlot() == 1 && p.getEndSlot() == 2
                        && p.getTeacherId().equals(2L));
        assertFalse(hitExisting, "回溯结果不应与库里已有排课撞场");
        assertFalse(hasConflict(r.getDraft()));
        // draft 内部 + existing 一起检查，确保跨集合也无重叠
        List<Placement> all = new java.util.ArrayList<>(r.getDraft());
        all.add(existing);
        assertFalse(hasConflict(all), "draft 与 existing 合起来也不能有冲突");
    }

    /** R1/R2 核心细节：同天、slot 部分重叠、周次相交才算撞场。 */
    @Test
    void partialSlotOverlapAndWeekIntersection() {
        // slot 1-2, weeks 1-8 与 slot 2-3, weeks 5-16 → 冲突
        Placement existing = new Placement(1L, 1L, 1L, 1, 1, 2, WeekSpan.of(1, 8));
        Placement candidate = new Placement(2L, 1L, 2L, 1, 2, 3, WeekSpan.of(5, 16));
        assertTrue(existing.slot().overlaps(candidate.slot()));
        assertTrue(existing.getWeeks().intersects(candidate.getWeeks()));

        // 周次不相交 → 不冲突
        Placement disjoint = new Placement(3L, 1L, 3L, 1, 2, 3, WeekSpan.of(9, 16));
        assertFalse(existing.getWeeks().intersects(disjoint.getWeeks()));

        // slot 不相交 → 不冲突
        Placement nextSlot = new Placement(4L, 1L, 4L, 1, 3, 4, WeekSpan.of(1, 8));
        assertFalse(existing.slot().overlaps(nextSlot.slot()));
    }

    /** week_range 多段语法解析。 */
    @Test
    void weekSpanParsing() {
        WeekSpan span = WeekSpan.parse("1-8,10-16");
        assertEquals("1-8,10-16", span.toString());
        assertTrue(span.intersects(WeekSpan.of(7, 9)));
        assertFalse(span.intersects(WeekSpan.of(9, 9)));
        assertEquals("1-16", WeekSpan.parse("1-4,5-16").toString());
        assertThrows(IllegalArgumentException.class, () -> WeekSpan.parse("8-3"));
        assertThrows(IllegalArgumentException.class, () -> WeekSpan.parse("0-20"));
    }

    /** R3/R4：容量不足或类型不匹配时该课次进 unplaced 并给出归因。 */
    @Test
    void capacityAndTypeConstraints() {
        List<RoomInput> rooms = List.of(room(1, 30, "普通"));
        List<CourseInput> courses = List.of(course(1, 1, 60, 2, "阶梯"));

        Result r = engine.schedule(courses, rooms, List.of(), List.of(), 12);

        assertFalse(r.isSuccess());
        assertEquals(1, r.getUnplaced().size());
        assertTrue(r.getUnplaced().get(0).getReasons().containsKey("R4_教室类型不匹配"));
    }
}
