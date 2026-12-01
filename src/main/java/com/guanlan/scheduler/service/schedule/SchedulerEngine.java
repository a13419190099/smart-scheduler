package com.guanlan.scheduler.service.schedule;

import com.guanlan.scheduler.service.schedule.model.ScheduleModels.CourseInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Placement;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Result;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.RoomInput;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.RuleInput;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 排课门面：贪心先跑，失败才进回溯；回溯也失败则保留贪心部分解 + 冲突报告。
 *
 * <p>为什么回溯不从贪心 draft 继续：预置占用会让重放路径跟自己撞场。
 * 正确做法是把贪心落位当每个会话的第 0 候选，第一条 DFS 路径自然重放贪心。</p>
 */
@Service
public class SchedulerEngine {

    public static final int MAX_NODES = 50_000;
    public static final long TIME_LIMIT_MS = 3_000;

    private final GreedyScheduler greedyScheduler;
    private final BacktrackScheduler backtrackScheduler;

    public SchedulerEngine(GreedyScheduler greedyScheduler, BacktrackScheduler backtrackScheduler) {
        this.greedyScheduler = greedyScheduler;
        this.backtrackScheduler = backtrackScheduler;
    }

    public Result schedule(List<CourseInput> courses, List<RoomInput> rooms, List<RuleInput> rules,
                           List<Placement> existing, int slotsPerDay) {
        Result greedy = greedyScheduler.greedy(courses, rooms, rules, existing, slotsPerDay);
        if (greedy.isSuccess()) {
            return greedy;                                   // 常规数据不进回溯，省时
        }

        List<CourseInput> sorted = GreedyScheduler.sortCourses(courses);
        Result backtrack = backtrackScheduler.backtrack(sorted, greedy.getSessions(),
                greedy.getGreedySequence(), rooms, rules, existing, slotsPerDay,
                MAX_NODES, TIME_LIMIT_MS);
        if (backtrack.isSuccess()) {
            return backtrack;
        }

        // 兜底：贪心部分解不动，未落位课程与归因照原样返回，状态由业务层标为 DRAFT 且不落库。
        greedy.setExhausted(backtrack.isExhausted());
        greedy.setBudgetExceeded(backtrack.isBudgetExceeded());
        greedy.setNodes(backtrack.getNodes());
        return greedy;
    }
}
