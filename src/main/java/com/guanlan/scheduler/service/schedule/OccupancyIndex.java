package com.guanlan.scheduler.service.schedule;

import com.guanlan.scheduler.service.schedule.model.ScheduleModels.Placement;
import com.guanlan.scheduler.service.schedule.model.ScheduleModels.SlotInterval;
import com.guanlan.scheduler.service.schedule.model.WeekSpan;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 按教师 / 教室两张占用索引（设计文档第 3 节）。
 *
 * <p>为什么不用三维布尔数组：它表达不了 week_range 这种不规整周次；
 * 为什么不用区间树：单机 k 通常 < 30，线性扫描 O(k) 已经足够，回溯还要频繁撤销，
 * 列表的 place/unplace 天然对称。</p>
 */
public class OccupancyIndex {

    @Data
    @AllArgsConstructor
    private static class Entry {
        private int weekDay;
        private SlotInterval slot;
        private WeekSpan weeks;
    }

    private final Map<Long, List<Entry>> byTeacher = new HashMap<>();
    private final Map<Long, List<Entry>> byRoom = new HashMap<>();

    public boolean teacherFree(Long teacherId, int weekDay, SlotInterval slot, WeekSpan weeks) {
        return free(byTeacher.get(teacherId), weekDay, slot, weeks);
    }

    public boolean roomFree(Long roomId, int weekDay, SlotInterval slot, WeekSpan weeks) {
        return free(byRoom.get(roomId), weekDay, slot, weeks);
    }

    private boolean free(List<Entry> entries, int weekDay, SlotInterval slot, WeekSpan weeks) {
        if (entries == null) return true;
        for (Entry e : entries) {
            if (e.weekDay == weekDay
                    && e.slot.overlaps(slot)
                    && e.weeks.intersects(weeks)) {
                return false;
            }
        }
        return true;
    }

    /** 放置：两张索引各加一条。 */
    public void place(Placement p) {
        Entry e = new Entry(p.getWeekDay(), p.slot(), p.getWeeks());
        byTeacher.computeIfAbsent(p.getTeacherId(), k -> new ArrayList<>()).add(e);
        byRoom.computeIfAbsent(p.getRoomId(), k -> new ArrayList<>()).add(e);
    }

    /** 撤销：回溯退回时按值移除，保证 place/unplace 严格对称。 */
    public void unplace(Placement p) {
        Entry e = new Entry(p.getWeekDay(), p.slot(), p.getWeeks());
        List<Entry> t = byTeacher.get(p.getTeacherId());
        if (t != null) t.remove(e);
        List<Entry> r = byRoom.get(p.getRoomId());
        if (r != null) r.remove(e);
    }

    /** R12 用：统计某教师当天已排节数（按周次相交的条目计入）。 */
    public int teacherLoadOnDay(Long teacherId, int weekDay, WeekSpan weeks) {
        List<Entry> entries = byTeacher.get(teacherId);
        if (entries == null) return 0;
        int sum = 0;
        for (Entry e : entries) {
            if (e.weekDay == weekDay && e.weeks.intersects(weeks)) {
                sum += e.slot.endSlot() - e.slot.startSlot() + 1;
            }
        }
        return sum;
    }
}
