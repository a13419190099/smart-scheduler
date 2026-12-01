package com.guanlan.scheduler.service.schedule;

import com.guanlan.scheduler.service.schedule.model.ScheduleModels.CourseInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Placement;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Result;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.RoomInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.RuleInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Session;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 回溯兜底（设计文档第 5 节）。
 *
 * <p>关键设计：从空状态起步，把贪心落位放在该会话候选列表第 0 位，
 * 因此 DFS 第一条路径恰好重放贪心结果，失败才向其他分叉走——
 * 这样既不浪费贪心的工作，又能改掉先排课次给后排课次造成的死局。</p>
 */
@Component
public class BacktrackScheduler {

    public Result backtrack(List<CourseInput> sortedCourses, List<Session> sessions,
                            List<Placement> greedySequence, List<RoomInput> rooms,
                            List<RuleInput> rules, List<Placement> existing, int slotsPerDay,
                            int maxNodes, long timeLimitMs) {
        Result result = new Result();
        result.setSessions(sessions);
        Map<Long, CourseInput> courseMap = sortedCourses.stream()
                .collect(Collectors.toMap(CourseInput::getId, Function.identity(), (a, b) -> a));

        Search search = new Search(courseMap, sessions, greedySequence,
                new ConflictDetector(rooms, rules), rooms, slotsPerDay, maxNodes, timeLimitMs);
        // 与贪心一致：已落库课表也是占用，DFS 必须绕开，否则产出与库里撞场的「假成功」预览。
        // 这些条目是预置占用，不参与 assign/unplace 回溯，只提供 R1/R2 冲突判断。
        for (Placement p : existing) {
            search.occupancy.place(p);
        }
        boolean ok = search.dfs(0);

        result.setNodes(search.nodes);
        result.setBudgetExceeded(search.budgetExceeded);
        if (ok) {
            List<Placement> solution = new ArrayList<>();
            for (Placement p : search.assign) {
                if (p != null) solution.add(p);
            }
            result.setDraft(solution);
            result.setSuccess(true);
        } else {
            // 穷举耗尽 = 证明无解；预算超限 = 没搜完，不能说无解
            result.setExhausted(!search.budgetExceeded);
            result.setSuccess(false);
        }
        return result;
    }

    /** 把 DFS 状态收进一个内部类，避免一堆数组在方法间传来传去。 */
    private static class Search {
        final Map<Long, CourseInput> courseMap;
        final List<Session> sessions;
        final List<Placement> greedySequence;
        final ConflictDetector detector;
        final List<RoomInput> rooms;
        final int slotsPerDay;
        final int maxNodes;
        final long deadline;
        final Placement[] assign;
        int nodes = 0;
        boolean budgetExceeded = false;

        Search(Map<Long, CourseInput> courseMap, List<Session> sessions, List<Placement> greedySequence,
               ConflictDetector detector, List<RoomInput> rooms, int slotsPerDay,
               int maxNodes, long timeLimitMs) {
            this.courseMap = courseMap;
            this.sessions = sessions;
            this.greedySequence = greedySequence;
            this.detector = detector;
            this.rooms = rooms;
            this.slotsPerDay = slotsPerDay;
            this.maxNodes = maxNodes;
            this.deadline = System.nanoTime() + timeLimitMs * 1_000_000L;
            this.assign = new Placement[sessions.size()];
        }

        boolean dfs(int i) {
            nodes++;                                      // 与复演脚本同口径：一次展开算一个节点
            if (nodes > maxNodes || System.nanoTime() > deadline) {
                budgetExceeded = true;
                return false;
            }
            if (i == sessions.size()) return true;

            Session session = sessions.get(i);
            CourseInput course = courseMap.get(session.courseId());
            Placement greedyPick = greedySequence.get(i);

            for (Placement p : orderedCandidates(course, session, greedyPick)) {
                if (!detector.hardRulesPass(course, p, occupancy)) continue;
                occupancy.place(p);
                assign[i] = p;
                if (dfs(i + 1)) return true;
                occupancy.unplace(p);                     // 退回时必须对称撤销
                assign[i] = null;
            }
            return false;
        }

        private final OccupancyIndex occupancy = new OccupancyIndex();

        /** 候选顺序：贪心落位第 0 位；其余按静态分（R10/R13）+ 字典序。 */
        private List<Placement> orderedCandidates(CourseInput c, Session s, Placement greedyPick) {
            List<Placement> cands = new ArrayList<>();
            for (int day = 1; day <= 7; day++) {
                for (int start = 1; start + s.length() - 1 <= slotsPerDay; start++) {
                    int end = start + s.length() - 1;
                    for (RoomInput room : detector.candidateRooms(c)) {
                        if (!detector.configuredRulesPass(c.getTeacherId(), room.getId(), day)) continue;
                        cands.add(new Placement(c.getId(), c.getTeacherId(), room.getId(),
                                day, start, end, c.getWeeks()));
                    }
                }
            }
            cands.sort(Comparator
                    .comparingInt((Placement p) -> detector.staticScore(p))
                    .thenComparingInt(Placement::getWeekDay)
                    .thenComparingInt(Placement::getStartSlot)
                    .thenComparingLong(Placement::getRoomId));

            List<Placement> ordered = new ArrayList<>();
            if (greedyPick != null) ordered.add(greedyPick);
            for (Placement p : cands) {
                if (greedyPick != null && p.candidateKey().equals(greedyPick.candidateKey())) continue;
                ordered.add(p);
            }
            return ordered;
        }
    }
}
