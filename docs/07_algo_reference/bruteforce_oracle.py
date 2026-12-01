# -*- coding: utf-8 -*-
"""排课算法穷举判定器（bruteforce oracle）。

用途：对同一实例独立判定「是否存在完整无冲突落位方案」，用于与
scheduler_reference.py 对拍（验收标准 2）。设计上与参考实现刻意不同构：
  - 无贪心、无软分排序、无候选第 0 位：候选按 (weekDay, startSlot, classroomId) 字典序纯穷举；
  - 无预算：搜到找到解或穷尽整个候选空间为止（另有 node_cap 防御超大规模实例）；
  - 冲突判定不走占用索引，而是逐对（pairwise）比较——独立代码路径，避免与参考实现共错。
输出：{"solvable": bool, "witness": [...], "nodes": n, "timeout": bool}
跑法：python bruteforce_oracle.py --input case.json [--node-cap 300000]
"""
import argparse
import json
import sys

sys.stdout.reconfigure(encoding="utf-8")

RULE_T_ONLY = "TEACHER_ONLY_AVAILABLE"
RULE_T_UNAVAIL = "TEACHER_UNAVAILABLE"
RULE_R_UNAVAIL = "ROOM_UNAVAILABLE"


def normalize(case_input):
    g = json.loads(json.dumps(case_input))
    g.setdefault("slotsPerDay", 12)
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
    return g


def sessions_of(course):
    h, out = course["weeklyHours"], []
    while h >= 2:
        out.append(2)
        h -= 2
    if h == 1:
        out.append(1)
    return out


def mk(c, day, s, e, rid, si):
    return {"courseId": c["id"], "teacherId": c["teacherId"], "classroomId": rid,
            "weekDay": day, "startSlot": s, "endSlot": e,
            "weekStart": c["weekStart"], "weekEnd": c["weekEnd"],
            "termId": c["termId"], "sessionIndex": si}


def pair_conflict(a, b):
    """两个落位是否冲突：同 term + 同 day + slot 相交(含端点) + week 相交(含端点)
    + (同教师或同教室)。独立实现，不复用参考实现的 OccupancyIndex。"""
    if a["termId"] != b["termId"]:
        return False
    if a["weekDay"] != b["weekDay"]:
        return False
    if not (a["startSlot"] <= b["endSlot"] and b["startSlot"] <= a["endSlot"]):
        return False
    if not (a["weekStart"] <= b["weekEnd"] and b["weekStart"] <= a["weekEnd"]):
        return False
    return a["teacherId"] == b["teacherId"] or a["classroomId"] == b["classroomId"]


def static_ok(c, room, day, constraints, teachers):
    """静态硬规则 R3–R8（独立重写一遍，语义与参考实现一致）。"""
    t = teachers.get(c["teacherId"])
    if t is None or t.get("status") != "ACTIVE":
        return False                                              # R5
    if room["capacity"] < c["studentCount"]:
        return False                                              # R3
    if room["type"] != c["roomType"]:
        return False                                              # R4
    if room["status"] != "ACTIVE":
        return False                                              # R6
    for r in constraints:                                         # R8
        rt, tgt, days = r.get("ruleType"), r.get("targetId"), r.get("weekDays", [])
        if rt == RULE_T_ONLY and tgt == c["teacherId"] and day not in days:
            return False
        if rt == RULE_T_UNAVAIL and tgt == c["teacherId"] and day in days:
            return False
        if rt == RULE_R_UNAVAIL and tgt == room["id"] and day in days:
            return False
    return True


def solve_oracle(case_input, node_cap=300000):
    inp = normalize(case_input)
    slots = inp["slotsPerDay"]
    teachers = {t["id"]: t for t in inp.get("teachers", [])}
    rooms = inp.get("rooms", [])
    constraints = inp.get("constraints", [])
    existing = list(inp.get("existingSchedules", []))

    sessions = []
    for c in inp.get("courses", []):                              # 顺序无关存在性，用原序
        for si, length in enumerate(sessions_of(c)):
            cands = []
            for day in range(1, 8):
                for s in range(1, slots - length + 2):
                    e = s + length - 1
                    for room in rooms:
                        if static_ok(c, room, day, constraints, teachers):
                            cands.append(mk(c, day, s, e, room["id"], si))
            cands.sort(key=lambda p: (p["weekDay"], p["startSlot"], p["classroomId"]))
            sessions.append(cands)

    nodes = [0]
    timeout = [False]
    assign = [None] * len(sessions)

    def dfs(i):
        nodes[0] += 1
        if nodes[0] > node_cap:
            timeout[0] = True
            return False
        if i == len(sessions):
            return True
        for p in sessions[i]:
            bad = False
            for q in existing:
                if pair_conflict(p, q):
                    bad = True
                    break
            if not bad:
                for q in assign[:i]:
                    if q is not None and pair_conflict(p, q):
                        bad = True
                        break
            if bad:
                continue
            assign[i] = p
            if dfs(i + 1):
                return True
            assign[i] = None
        return False

    ok = dfs(0)
    witness = sorted([p for p in assign if p is not None],
                     key=lambda p: (p["courseId"], p["sessionIndex"],
                                    p["weekDay"], p["startSlot"], p["classroomId"]))
    return {"solvable": ok and not timeout[0], "witness": witness,
            "nodes": nodes[0], "timeout": timeout[0]}


def validate(placements, case_input):
    """独立校验一份完整落位方案：无两两冲突、且不与已入库 schedule 撞场。"""
    inp = normalize(case_input)
    existing = list(inp.get("existingSchedules", []))
    allp = existing + list(placements)
    for i in range(len(placements)):
        for j in range(len(allp)):
            if j == len(existing) + i:
                continue                       # 跳过落位与它自己的自比较
            if pair_conflict(placements[i], allp[j]):
                return False
    # 完整性：每个课次恰好落位一次
    want = []
    for c in inp.get("courses", []):
        for si, _ in enumerate(sessions_of(c)):
            want.append((c["id"], si))
    got = sorted((p["courseId"], p["sessionIndex"]) for p in placements)
    return want == got


def main():
    ap = argparse.ArgumentParser(description="排课算法穷举判定器")
    ap.add_argument("--input", required=True)
    ap.add_argument("--node-cap", type=int, default=300000)
    ap.add_argument("--output")
    args = ap.parse_args()
    with open(args.input, encoding="utf-8") as f:
        data = json.load(f)
    case_input = data.get("input", data) if isinstance(data, dict) else data
    result = solve_oracle(case_input, args.node_cap)
    text = json.dumps(result, ensure_ascii=False, indent=2, sort_keys=True)
    if args.output:
        with open(args.output, "w", encoding="utf-8") as f:
            f.write(text + "\n")
    else:
        print(text)


if __name__ == "__main__":
    main()
