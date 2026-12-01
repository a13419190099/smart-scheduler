# -*- coding: utf-8 -*-
"""排课算法参考实现（Python 复刻）。

对应文档：docs/02_scheduler_algo/排课算法设计_v1.md（R1–R13、贪心+回溯伪代码、预算兜底）
        + docs/01_arch_review/W4_架构设计模板_定稿.md 的 B1/B2 修订（term 维度、week_start/week_end 区间列）。
输入/输出 JSON 契约见 docs/07_algo_reference/对拍报告.md §5。

跑法：
  python scheduler_reference.py --input cases/normal-001.json --output out.json
  type case.json | python scheduler_reference.py > out.json

与文档伪代码的已知差异逐条列在对拍报告 §4（均有理由，无未说明差异）。
"""
import argparse
import json
import sys
import time

sys.stdout.reconfigure(encoding="utf-8")

DEFAULT_MAX_NODES = 50000      # 文档 §5.2 预算
DEFAULT_TIME_LIMIT_MS = 3000
WEEKEND_DAYS = (6, 7)          # R10 周末
SAME_DAY_PENALTY = 50          # R11 同课同天
DAILY_LOAD_PENALTY = 80        # R12 教师当日负载达上限
LATE_SLOT_PENALTY = 30         # R13 晚段(slot>=9)
LATE_SLOT_FROM = 9
DEFAULT_DAILY_LOAD_LIMIT = 6   # R12 上限，可由 input.dailyLoadLimit 覆盖

RULE_T_ONLY = "TEACHER_ONLY_AVAILABLE"
RULE_T_UNAVAIL = "TEACHER_UNAVAILABLE"
RULE_R_UNAVAIL = "ROOM_UNAVAILABLE"


class Budget:
    """文档 §5.2：节点 = 一次 dfs 展开；入口判定，超限置 hit 并立即止损。"""

    def __init__(self, max_nodes=None, time_limit_ms=None):
        self.max_nodes = DEFAULT_MAX_NODES if max_nodes is None else max_nodes
        self.time_limit_ms = time_limit_ms
        self.nodes = 0
        self.hit = False
        self._t0 = time.perf_counter()

    def tick_and_exceeded(self):
        self.nodes += 1
        if self.nodes > self.max_nodes:
            self.hit = True
            return True
        if self.time_limit_ms is not None:
            if (time.perf_counter() - self._t0) * 1000.0 > self.time_limit_ms:
                self.hit = True
                return True
        return False


class OccupancyIndex:
    """文档 §3：按教师/教室两张占用列表；冲突 = 同 term + 同 day + slot 区间相交(含端点)
    + week 区间相交(含端点)。R1/R2 在此判定；R11/R12 等软规则在打分处处理。"""

    def __init__(self):
        self.by_teacher = {}   # tid -> [entry]
        self.by_room = {}      # rid -> [entry]

    @staticmethod
    def _entry(term, tid, rid, day, s, e, ws, we):
        return {"term": term, "t": tid, "r": rid, "day": day, "s": s, "e": e, "ws": ws, "we": we}

    def seed(self, placements):
        for p in placements:
            ent = self._entry(p["termId"], p["teacherId"], p["classroomId"],
                              p["weekDay"], p["startSlot"], p["endSlot"],
                              p["weekStart"], p["weekEnd"])
            self.by_teacher.setdefault(p["teacherId"], []).append(ent)
            self.by_room.setdefault(p["classroomId"], []).append(ent)

    @staticmethod
    def _blocked(entries, term, day, s, e, ws, we):
        for ent in entries:
            if ent["term"] != term:
                continue  # 跨学期不冲突（定稿模板 B1：冲突限定同学期）
            if ent["day"] != day:
                continue
            if not (s <= ent["e"] and ent["s"] <= e):
                continue  # slot 区间相交（含端点）——唯一索引拦不住的部分重叠在此拦截
            if not (ws <= ent["we"] and ent["ws"] <= we):
                continue  # week 区间相交（含端点）
            return True
        return False

    def teacher_free(self, tid, term, day, s, e, ws, we):
        return not self._blocked(self.by_teacher.get(tid, []), term, day, s, e, ws, we)

    def room_free(self, rid, term, day, s, e, ws, we):
        return not self._blocked(self.by_room.get(rid, []), term, day, s, e, ws, we)

    def place(self, p):
        ent = self._entry(p["termId"], p["teacherId"], p["classroomId"],
                          p["weekDay"], p["startSlot"], p["endSlot"],
                          p["weekStart"], p["weekEnd"])
        self.by_teacher.setdefault(p["teacherId"], []).append(ent)
        self.by_room.setdefault(p["classroomId"], []).append(ent)

    def unplace(self, p):
        ent = self._entry(p["termId"], p["teacherId"], p["classroomId"],
                          p["weekDay"], p["startSlot"], p["endSlot"],
                          p["weekStart"], p["weekEnd"])
        self.by_teacher[p["teacherId"]].remove(ent)
        self.by_room[p["classroomId"]].remove(ent)


# ---------- 输入规范化 ----------

def norm_input(inp):
    """补默认值，返回独立副本，避免调用方数据被就地修改。"""
    g = json.loads(json.dumps(inp))
    g.setdefault("slotsPerDay", 12)
    g.setdefault("dailyLoadLimit", DEFAULT_DAILY_LOAD_LIMIT)
    for t in g.get("teachers", []):
        t.setdefault("status", "ACTIVE")
    for r in g.get("rooms", []):
        r.setdefault("status", "ACTIVE")
    for c in g.get("courses", []):
        c.setdefault("weekStart", 1)
        c.setdefault("weekEnd", 16)
        c.setdefault("termId", "DEFAULT")
    for p in g.get("existingSchedules", []):
        p.setdefault("termId", "DEFAULT")
        p.setdefault("weekStart", 1)
        p.setdefault("weekEnd", 16)
    b = g.setdefault("budget", {})
    b.setdefault("maxNodes", DEFAULT_MAX_NODES)
    b.setdefault("timeLimitMs", DEFAULT_TIME_LIMIT_MS)
    return g


# ---------- 文档 §1.3 / §4.1 ----------

def sessions_of(course):
    """课次拆分：2 连堂优先，余 1 单节；长课次在前。"""
    h, out = course["weeklyHours"], []
    while h >= 2:
        out.append(2)
        h -= 2
    if h == 1:
        out.append(1)
    return out


def hard_rule_count(course, constraints):
    """排序第三键：绑定到该课程教师的硬规则条数（文档 §4.1 '绑定硬规则数降序'）。"""
    tid = course["teacherId"]
    return sum(1 for r in constraints if r.get("targetId") == tid)


def sort_courses(courses, constraints):
    """§4.1：人数降序 → 学时降序 → 绑定硬规则数降序 → id 升序（确定性兜底）。"""
    return sorted(courses, key=lambda c: (-c["studentCount"], -c["weeklyHours"],
                                          -hard_rule_count(c, constraints), c["id"]))


def rooms_for(course, rooms):
    """best-fit：R3 容量 + R4 类型严格匹配 + R6 状态过滤后按容量升序（同容量按 id 兜底）。"""
    ok = [r for r in rooms
          if r["status"] == "ACTIVE"
          and r["capacity"] >= course["studentCount"]
          and r["type"] == course["roomType"]]
    return sorted(ok, key=lambda r: (r["capacity"], r["id"]))


# ---------- 硬规则（静态部分 R3–R8，动态 R1/R2 在索引） ----------

def rules_violated(constraints, teacher_id, room_id, day):
    """返回该 (教师, 教室, day) 违反的 R8 规则代码列表。"""
    codes = []
    for r in constraints:
        rt, tgt, days = r.get("ruleType"), r.get("targetId"), r.get("weekDays", [])
        if rt == RULE_T_ONLY and tgt == teacher_id and day not in days:
            codes.append(RULE_T_ONLY)
        elif rt == RULE_T_UNAVAIL and tgt == teacher_id and day in days:
            codes.append(RULE_T_UNAVAIL)
        elif rt == RULE_R_UNAVAIL and tgt == room_id and day in days:
            codes.append(RULE_R_UNAVAIL)
    return codes


def static_block_codes(course, room, day, constraints, teachers, rooms_by_id):
    """返回候选的静态阻断代码集合（R3/R4/R5/R6/R8）；空集 = 静态可用。"""
    codes = []
    teacher = teachers.get(course["teacherId"])
    if teacher is None or teacher.get("status") != "ACTIVE":
        codes.append("TEACHER_STATUS")                     # R5
    if room["capacity"] < course["studentCount"]:
        codes.append("ROOM_CAPACITY")                      # R3
    if room["type"] != course["roomType"]:
        codes.append("ROOM_TYPE")                          # R4（严格匹配）
    if room["status"] != "ACTIVE":
        codes.append("ROOM_STATUS")                        # R6
    codes.extend(rules_violated(constraints, course["teacherId"], room["id"], day))  # R8
    return codes


# ---------- 软规则 R10/R11/R12/R13 ----------

def full_soft_score(course, day, start, length, draft, daily_load_limit):
    """贪心打分：R10+R11+R12+R13 全部参与（文档 §2.3/§4.3 softScore）。"""
    score = 0
    if day in WEEKEND_DAYS:
        score += 1000                                      # R10
    if any(p["courseId"] == course["id"] and p["weekDay"] == day for p in draft):
        score += SAME_DAY_PENALTY                          # R11
    load = sum(p["endSlot"] - p["startSlot"] + 1 for p in draft
               if p["teacherId"] == course["teacherId"] and p["weekDay"] == day)
    if load + length >= daily_load_limit:
        score += DAILY_LOAD_PENALTY                        # R12
    if start >= LATE_SLOT_FROM:
        score += LATE_SLOT_PENALTY                         # R13
    return score


def static_soft_score(day, start):
    """回溯候选静态分：只含 R10/R13（§4.2 注：R11/R12 依赖兄弟课次落位，不进静态排序）。"""
    return (1000 if day in WEEKEND_DAYS else 0) + (LATE_SLOT_PENALTY if start >= LATE_SLOT_FROM else 0)


# ---------- 落位构造 ----------

def mk(course, day, s, e, room_id, session_index):
    return {"courseId": course["id"], "teacherId": course["teacherId"],
            "classroomId": room_id, "weekDay": day, "startSlot": s, "endSlot": e,
            "weekStart": course["weekStart"], "weekEnd": course["weekEnd"],
            "termId": course["termId"], "sessionIndex": session_index}


def fits(idx, course, p):
    """动态硬规则 R1/R2（§4.3 greedy 内联判定 / §5.2 dfs fits）。"""
    return idx.teacher_free(p["teacherId"], p["termId"], p["weekDay"],
                            p["startSlot"], p["endSlot"], p["weekStart"], p["weekEnd"]) and \
           idx.room_free(p["classroomId"], p["termId"], p["weekDay"],
                         p["startSlot"], p["endSlot"], p["weekStart"], p["weekEnd"])


# ---------- §4.3 贪心 ----------

def greedy(inp):
    idx = OccupancyIndex()
    idx.seed(inp.get("existingSchedules", []))
    draft, unplaced = [], []
    teachers = {t["id"]: t for t in inp.get("teachers", [])}
    constraints = inp.get("constraints", [])
    slots = inp["slotsPerDay"]
    limit = inp["dailyLoadLimit"]
    for c in sort_courses(inp.get("courses", []), constraints):
        for si, length in enumerate(sessions_of(c)):
            best, best_key = None, None
            for day in range(1, 8):                                        # 全扫，不早停
                for s in range(1, slots - length + 2):
                    e = s + length - 1
                    for room in rooms_for(c, inp.get("rooms", [])):
                        if static_block_codes(c, room, day, constraints, teachers, None):
                            continue                                       # R3–R8 静态
                        p = mk(c, day, s, e, room["id"], si)
                        if not fits(idx, c, p):
                            continue                                       # R1/R2 动态
                        sc = full_soft_score(c, day, s, length, draft, limit)
                        key = (sc, day, s, room["id"])                     # 确定性 tie-break
                        if best is None or key < best_key:
                            best, best_key = p, key
            if best is None:
                unplaced.append({"courseId": c["id"], "length": length, "sessionIndex": si})
                continue                                                   # 贪心不回退
            idx.place(best)
            draft.append(best)
    return draft, unplaced


def build_greedy_seq(courses, constraints, draft, unplaced):
    """回溯用：与 sessions 同序的 [贪心落位|None]；同课同长度多课次按生成顺序逐一消费。"""
    draft = list(draft)
    seq = []
    for c in sort_courses(courses, constraints):
        for si, length in enumerate(sessions_of(c)):
            hit = [p for p in draft
                   if p["courseId"] == c["id"] and p["endSlot"] - p["startSlot"] + 1 == length]
            take = hit[0] if hit else None
            if take:
                draft.remove(take)
            seq.append(take)
    return seq


# ---------- §5.2 回溯 ----------

def backtrack(courses, constraints, rooms, teachers, slots, greedy_seq,
              existing, budget, daily_load_limit):
    """空状态起步（不预置贪心 draft，但必须载入已入库 schedule，否则补排会撞已排课）；
    各会话候选第 0 位 = 该会话的贪心落位，首条 DFS 路径即重放贪心。"""
    sessions = [(c, si, length)
                for c in sort_courses(courses, constraints)
                for si, length in enumerate(sessions_of(c))]
    assert len(sessions) == len(greedy_seq)
    state = OccupancyIndex()
    state.seed(existing)
    assign = [None] * len(sessions)

    def candidates_of(ci):
        c, si, length = sessions[ci]
        cands = []
        for day in range(1, 8):
            for s in range(1, slots - length + 2):
                e = s + length - 1
                for room in rooms_for(c, rooms):
                    if static_block_codes(c, room, day, constraints, teachers, None):
                        continue
                    cands.append((static_soft_score(day, s), day, s, e, room["id"]))
        cands.sort(key=lambda x: (x[0], x[1], x[2], x[4]))   # 静态分(R10/R13) + 字典序
        ordered = []
        greedy_pick = greedy_seq[ci]
        if greedy_pick is not None:
            ordered.append(greedy_pick)                       # 候选第 0 位 = 贪心落位
        for (static, day, s, e, rid) in cands:
            p = mk(c, day, s, e, rid, si)
            if greedy_pick is not None and \
               (p["weekDay"], p["startSlot"], p["endSlot"], p["classroomId"]) == \
               (greedy_pick["weekDay"], greedy_pick["startSlot"],
                greedy_pick["endSlot"], greedy_pick["classroomId"]):
                continue
            ordered.append(p)
        return ordered

    def dfs(i):
        if budget.tick_and_exceeded():
            return False                                      # 超限立即止损（§5.2）
        if i == len(sessions):
            return True
        for p in candidates_of(i):
            if not fits(state, sessions[i][0], p):
                continue
            state.place(p)
            assign[i] = p
            if dfs(i + 1):
                return True
            state.unplace(p)                                  # 对称撤销
            assign[i] = None
            if budget.hit:
                return False                                  # 预算已超限，不再尝试兄弟候选
        return False                                          # 本层候选耗尽，向上回退

    ok = dfs(0)
    final = [p for p in assign if p is not None] if ok else []
    return ok, budget.nodes, budget.hit, final


# ---------- §5.3 冲突归因报告 ----------

def conflict_report(inp, draft, unplaced):
    """对每个未落位课次，枚举全部候选并统计各候选被哪些规则挡住（一个候选可计入多个原因）。"""
    teachers = {t["id"]: t for t in inp.get("teachers", [])}
    constraints = inp.get("constraints", [])
    idx = OccupancyIndex()
    idx.seed(inp.get("existingSchedules", []))
    for p in draft:
        idx.place(p)
    slots = inp["slotsPerDay"]
    report = []
    codes_all = set()
    courses_by_id = {c["id"]: c for c in inp.get("courses", [])}
    for u in unplaced:
        c = courses_by_id[u["courseId"]]
        length = u["length"]
        counter = {}
        for day in range(1, 8):
            for s in range(1, slots - length + 2):
                e = s + length - 1
                for room in inp.get("rooms", []):
                    codes = set(static_block_codes(c, room, day, constraints, teachers, None))
                    if not idx.teacher_free(c["teacherId"], c["termId"], day, s, e,
                                            c["weekStart"], c["weekEnd"]):
                        codes.add("TEACHER_CONFLICT")          # R1
                    if not idx.room_free(room["id"], c["termId"], day, s, e,
                                         c["weekStart"], c["weekEnd"]):
                        codes.add("ROOM_CONFLICT")             # R2
                    for code in codes:
                        counter[code] = counter.get(code, 0) + 1
        codes_all.update(counter.keys())
        report.append({"courseId": c["id"], "length": length,
                       "sessionIndex": u["sessionIndex"], "reasons": counter})
    return {"conflictCodes": sorted(codes_all), "conflictReport": report}


# ---------- 主入口 ----------

def solve(case_input):
    inp = norm_input(case_input)
    draft, unplaced = greedy(inp)
    result = {
        "kind": None,
        "backtrackUsed": False,
        "nodesExplored": 0,
        "budgetExhausted": False,
        "placements": [],
        "unplacedSessions": [],
        "conflictCodes": [],
        "conflictReport": [],
    }

    def canon(placements):
        return sorted(placements, key=lambda p: (p["courseId"], p["sessionIndex"],
                                                 p["weekDay"], p["startSlot"], p["classroomId"]))

    if not unplaced:                                            # 触发边界：unplaced 为空不进回溯
        result["kind"] = "placed"
        result["placements"] = canon(draft)
        return result

    result["unplacedSessions"] = sorted(
        ({"courseId": u["courseId"], "length": u["length"], "sessionIndex": u["sessionIndex"]}
         for u in unplaced), key=lambda x: (x["courseId"], x["sessionIndex"]))
    budget = Budget(inp["budget"].get("maxNodes"), inp["budget"].get("timeLimitMs"))
    greedy_seq = build_greedy_seq(inp.get("courses", []), inp.get("constraints", []),
                                  draft, unplaced)
    ok, nodes, hit, final = backtrack(
        inp.get("courses", []), inp.get("constraints", []), inp.get("rooms", []),
        {t["id"]: t for t in inp.get("teachers", [])}, inp["slotsPerDay"],
        greedy_seq, inp.get("existingSchedules", []), budget, inp["dailyLoadLimit"])
    result["nodesExplored"] = nodes
    result["budgetExhausted"] = hit
    if ok:
        result["kind"] = "placed"
        result["backtrackUsed"] = True
        result["placements"] = canon(final)
        result["unplacedSessions"] = []
        return result
    # 兜底（§5.3）：保留贪心部分解 + 冲突报告；穷举耗尽=证明无解，预算超限=未证明
    result["kind"] = "budget_exhausted" if hit else "unsolvable"
    result["placements"] = canon(draft)
    rep = conflict_report(inp, draft, unplaced)
    result["conflictCodes"] = rep["conflictCodes"]
    result["conflictReport"] = rep["conflictReport"]
    return result


def main():
    ap = argparse.ArgumentParser(description="排课算法参考实现（Python 复刻）")
    ap.add_argument("--input", required=True, help="用例 JSON 路径（含 input 字段或直接是 input）")
    ap.add_argument("--output", help="输出 JSON 路径；缺省打到 stdout")
    args = ap.parse_args()
    with open(args.input, encoding="utf-8") as f:
        data = json.load(f)
    case_input = data.get("input", data) if isinstance(data, dict) else data
    result = solve(case_input)
    text = json.dumps(result, ensure_ascii=False, indent=2, sort_keys=True)
    if args.output:
        with open(args.output, "w", encoding="utf-8") as f:
            f.write(text + "\n")
    else:
        print(text)


if __name__ == "__main__":
    main()
