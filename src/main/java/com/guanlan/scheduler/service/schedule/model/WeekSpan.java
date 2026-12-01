package com.guanlan.scheduler.service.schedule.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 周次区间集合。文档 1.2 支持 "1-16" / "1,3,5" / "1-8,10-16" 三种写法。
 *
 * <p>为什么不用字符串直接比：字符串 "1-16" 和 "5-8" 字面不同但周次相交，
 * 唯一索引拦不住，必须在这里解析成区间后做数学判定。</p>
 */
public final class WeekSpan {
    private final List<int[]> segments;

    private WeekSpan(List<int[]> segments) {
        this.segments = segments;
    }

    /** 单区间，业务层从 schedule.week_start / week_end 构造时用。 */
    public static WeekSpan of(int start, int end) {
        if (start < 1 || end > 53 || start > end) {
            throw new IllegalArgumentException("非法周次区间: " + start + "-" + end);
        }
        return new WeekSpan(List.of(new int[]{start, end}));
    }

    /** 解析文档约定的 week_range 字符串，并把相邻段合并规范化。 */
    public static WeekSpan parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("week_range 不能为空");
        }
        List<int[]> segs = new ArrayList<>();
        for (String raw : text.split(",")) {
            String part = raw.trim();
            if (part.isEmpty()) {
                throw new IllegalArgumentException("week_range 含空片段: " + text);
            }
            if (part.contains("-")) {
                String[] ab = part.split("-", -1);
                if (ab.length != 2) {
                    throw new IllegalArgumentException("week_range 格式错误: " + part);
                }
                int a = parseWeek(ab[0], text);
                int b = parseWeek(ab[1], text);
                if (a > b) {
                    throw new IllegalArgumentException("week_range 起止颠倒: " + part);
                }
                segs.add(new int[]{a, b});
            } else {
                int a = parseWeek(part, text);
                segs.add(new int[]{a, a});
            }
        }
        segs.sort(Comparator.comparingInt(s -> s[0]));
        List<int[]> merged = new ArrayList<>();
        for (int[] s : segs) {
            if (!merged.isEmpty() && s[0] <= merged.get(merged.size() - 1)[1] + 1) {
                int[] last = merged.get(merged.size() - 1);
                last[1] = Math.max(last[1], s[1]);
            } else {
                merged.add(new int[]{s[0], s[1]});
            }
        }
        return new WeekSpan(merged);
    }

    private static int parseWeek(String s, String origin) {
        try {
            int v = Integer.parseInt(s.trim());
            if (v < 1 || v > 53) {
                throw new IllegalArgumentException("周次超出范围: " + s + " in " + origin);
            }
            return v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("week_range 含非数字: " + s + " in " + origin);
        }
    }

    public List<int[]> segments() {
        List<int[]> copy = new ArrayList<>();
        for (int[] s : segments) copy.add(new int[]{s[0], s[1]});
        return copy;
    }

    /** 区间相交判定：sa.start <= sb.end && sb.start <= sa.end。 */
    public boolean intersects(WeekSpan other) {
        for (int[] sa : segments) {
            for (int[] sb : other.segments) {
                if (sa[0] <= sb[1] && sb[0] <= sa[1]) return true;
            }
        }
        return false;
    }

    public int firstWeek() { return segments.get(0)[0]; }
    public int lastWeek() { return segments.get(segments.size() - 1)[1]; }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < segments.size(); i++) {
            if (i > 0) sb.append(',');
            int[] s = segments.get(i);
            sb.append(s[0] == s[1] ? s[0] : s[0] + "-" + s[1]);
        }
        return sb.toString();
    }

    /** 回溯撤销占用时要按值移除条目，因此必须按规范串比较而不是数组引用。 */
    @Override
    public boolean equals(Object o) {
        return o instanceof WeekSpan && toString().equals(o.toString());
    }

    @Override
    public int hashCode() {
        return toString().hashCode();
    }
}
