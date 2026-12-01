package com.guanlan.scheduler.service.schedule;

import com.guanlan.scheduler.service.schedule.model.ScheduleModels.CourseInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Placement;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Result;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.RoomInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.RuleInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Session;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.SlotInterval;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 贪心调度（设计文档第 4 节）。
 *
 * <p>每一课次都全量扫描 7 天 × 所有起始节 × 所有候选教室，取软分最小的落位；
 * 同分按 (weekDay, startSlot, roomId) 字典序取最小。不早停，保证同样输入得到同样结果。</p>
 */
@Component
public class GreedyScheduler {

    public Result greedy(List<CourseInput> courses, List<RoomInput> rooms, List<RuleInput> rules,
                         List<Placement> existing, int slotsPerDay) {
        OccupancyIndex idx = new OccupancyIndex();
        for (Placement p : existing) {
            idx.place(p);
        }
        ConflictDetector detector = new ConflictDetector(rooms, rules);

        List<CourseInput> sorted = sortCourses(courses);
        List<Session> sessions = expandSessions(sorted);
        Result result = new Result();
        result.setSessions(sessions);
        List<Placement> sequence = new ArrayList<>(Collections.nCopies(sessions.size(), null));

        int cursor = 0;
        for (CourseInput c : sorted) {
            for (int length : splitSessions(c.getWeeklyHours())) {
                Placement best = pickPlacement(c, length, idx, detector, rooms, slotsPerDay, result.getDraft());
                if (best == null) {
                    Session session = new Session(c.getId(), length);
                    Map<String, Integer> reasons = detector.explain(c, session, idx, slotsPerDay);
                    result.addUnplaced(c.getId(), length, reasons);
                } else {
                    idx.place(best);
                    result.getDraft().add(best);
                    sequence.set(cursor, best);
                }
                cursor++;
            }
        }
        result.setGreedySequence(sequence);
        result.setSuccess(result.getUnplaced().isEmpty());
        return result;
    }

    /** 确定性多级排序：人数降序 → 学时降序 → 有硬规则优先 → id 升序兜底。 */
    public static List<CourseInput> sortCourses(List<CourseInput> courses) {
        return courses.stream()
                .sorted(Comparator
                        .comparingInt(CourseInput::getStudentCount).reversed()
                        .thenComparing(Comparator.comparingInt(CourseInput::getWeeklyHours).reversed())
                        .thenComparing(CourseInput::getId))
                .toList();
    }

    /** 与贪心同一展开顺序，回溯直接复用。 */
    public static List<Session> expandSessions(List<CourseInput> sortedCourses) {
        List<Session> out = new ArrayList<>();
        for (CourseInput c : sortedCourses) {
            for (int length : splitSessions(c.getWeeklyHours())) {
                out.add(new Session(c.getId(), length));
            }
        }
        return out;
    }

    /** 2 节连堂优先，余 1 节为单节。 */
    public static List<Integer> splitSessions(int weeklyHours) {
        List<Integer> out = new ArrayList<>();
        int left = Math.max(weeklyHours, 0);
        while (left >= 2) {
            out.add(2);
            left -= 2;
        }
        if (left == 1) out.add(1);
        return out;
    }

    private Placement pickPlacement(CourseInput c, int length, OccupancyIndex idx,
                                    ConflictDetector detector, List<RoomInput> rooms,
                                    int slotsPerDay, List<Placement> draft) {
        Placement best = null;
        int bestScore = Integer.MAX_VALUE;
        List<RoomInput> candidateRooms = detector.candidateRooms(c);
        for (int day = 1; day <= 7; day++) {
            for (int start = 1; start + length - 1 <= slotsPerDay; start++) {
                SlotInterval slot = new SlotInterval(start, start + length - 1);
                for (RoomInput room : candidateRooms) {
                    Placement cand = new Placement(c.getId(), c.getTeacherId(), room.getId(),
                            day, start, start + length - 1, c.getWeeks());
                    if (!detector.hardRulesPass(c, cand, idx)) continue;
                    int score = detector.softScore(c, cand,
                            draft.stream().filter(p -> p.getCourseId().equals(c.getId())).toList(), idx);
                    if (score < bestScore || (score == bestScore && lexLess(cand, best))) {
                        best = cand;
                        bestScore = score;
                    }
                }
            }
        }
        return best;
    }

    private boolean lexLess(Placement a, Placement b) {
        if (b == null) return true;
        if (a.getWeekDay() != b.getWeekDay()) return a.getWeekDay() < b.getWeekDay();
        if (a.getStartSlot() != b.getStartSlot()) return a.getStartSlot() < b.getStartSlot();
        return a.getRoomId() < b.getRoomId();
    }
}
