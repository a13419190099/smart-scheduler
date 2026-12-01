# -*- coding: utf-8 -*-
"""用例生成 + 对拍 + 回归校验脚本（固定随机种子，可复跑）。

子命令：
  generate   生成 curated + 随机用例到 cases/（期望值先经 参考实现 vs 穷举 oracle 双一致后才冻结）
  verify     重跑 cases/ 全部用例，逐条断言 expected（回归入口，JUnit 消费同口径）
  cross N    随机生成 N 个实例做 参考实现 vs oracle 对拍（验收标准 2：≥500，不一致=0）

跑法：
  python gen_cases.py generate
  python gen_cases.py verify
  python gen_cases.py cross 600
"""
import argparse
import copy
import json
import os
import random
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.stdout.reconfigure(encoding="utf-8")

import scheduler_reference as REF          # noqa: E402
import bruteforce_oracle as ORA            # noqa: E402

CASE_DIR = os.path.join(HERE, "cases")
PER_CATEGORY_TARGET = 17                   # 6 类 × 17 = 102 ≥ 100
# oracle 穷举节点上限：无解随机实例需 oracle 完整穷举证明，超过此规模的实例
# 直接跳过不冻结（候选充足；也保证 verify 回归重跑 oracle 的耗时可控）
ORACLE_NODE_CAP = 30000

CATEGORIES = ["normal", "backtrack", "unsolvable",
              "week_overlap", "same_start_slot", "budget"]

ROOM_TYPES = ["NORMAL", "LAB", "TIERED"]


# ---------------------------------------------------------------- 基础工具

def pt(p):
    return (p["courseId"], p["teacherId"], p["classroomId"], p["weekDay"],
            p["startSlot"], p["endSlot"], p["weekStart"], p["weekEnd"], p["termId"])


def default_input():
    # curated 用例默认带 T1–T3 三位在职教师（r5-01 / 随机生成器会各自覆盖）
    return {
        "slotsPerDay": 4,
        "dailyLoadLimit": 6,
        "teachers": [{"id": "T1", "status": "ACTIVE"},
                     {"id": "T2", "status": "ACTIVE"},
                     {"id": "T3", "status": "ACTIVE"}],
        "rooms": [], "constraints": [],
        "courses": [], "existingSchedules": [],
        "budget": {"maxNodes": 50000, "timeLimitMs": 3000},
    }


def run_ref(inp):
    return REF.solve(inp)


def run_oracle(inp):
    return ORA.solve_oracle(inp, ORACLE_NODE_CAP)


def ref_greedy_fails(inp):
    """只跑贪心部分：unplaced 是否非空。"""
    g = REF.norm_input(copy.deepcopy(inp))
    _, unplaced = REF.greedy(g)
    return len(unplaced) > 0


def cross_check(inp, ref_result):
    """对拍口径：placed ⇔ oracle.solvable；placed 方案必须过 oracle 独立校验；
    unsolvable ⇒ oracle 穷尽确认无解。返回 (agree: bool, oracle_result, note)。"""
    o = run_oracle(inp)
    if o["timeout"]:
        return None, o, "oracle_timeout"
    if ref_result["kind"] == "placed":
        ok = o["solvable"] and ORA.validate(ref_result["placements"], inp)
        return ok, o, "" if ok else "ref placed but oracle disagrees/invalid"
    if ref_result["kind"] == "unsolvable":
        ok = (o["solvable"] is False)
        return ok, o, "" if ok else "ref unsolvable but oracle found solution"
    return None, o, "budget_exhausted_not_comparable"


# ---------------------------------------------------------------- 期望冻结与断言

def freeze_expected(inp, ref_result):
    exp = {
        "kind": ref_result["kind"],
        "backtrackUsed": ref_result["backtrackUsed"],
        "budgetExhausted": ref_result["budgetExhausted"],
        "placements": ref_result["placements"],
        "unplacedSessions": ref_result["unplacedSessions"],
        "conflictCodes": ref_result["conflictCodes"],
        "nodesExact": None,
        "nodesMax": None,
    }
    return exp


def assert_case(case):
    """对一条冻结用例做全量断言（verify 子命令与 Java 消费口径一致）。"""
    inp = case["input"]
    exp = case["expected"]
    got = run_ref(inp)
    errs = []
    if got["kind"] != exp["kind"]:
        errs.append(f"kind {got['kind']} != {exp['kind']}")
    if got["backtrackUsed"] != exp["backtrackUsed"]:
        errs.append(f"backtrackUsed {got['backtrackUsed']} != {exp['backtrackUsed']}")
    if got["budgetExhausted"] != exp["budgetExhausted"]:
        errs.append(f"budgetExhausted {got['budgetExhausted']} != {exp['budgetExhausted']}")
    if exp.get("placements") is not None and got["placements"] != exp["placements"]:
        errs.append("placements mismatch")
    if exp.get("unplacedSessions") is not None and \
            got["unplacedSessions"] != exp["unplacedSessions"]:
        errs.append("unplacedSessions mismatch")
    if exp.get("conflictCodes") is not None and got["conflictCodes"] != exp["conflictCodes"]:
        errs.append(f"conflictCodes {got['conflictCodes']} != {exp['conflictCodes']}")
    if exp.get("nodesExact") is not None and got["nodesExplored"] != exp["nodesExact"]:
        errs.append(f"nodesExplored {got['nodesExplored']} != {exp['nodesExact']}")
    if exp.get("nodesMax") is not None and got["nodesExplored"] > exp["nodesMax"] + 1:
        errs.append(f"nodesExplored {got['nodesExplored']} > nodesMax+1 {exp['nodesMax'] + 1}")
    # 不变量：placed 方案必须自洽（oracle 独立校验），穷举耗尽的 unsolvable 必须真无解
    if got["kind"] == "placed":
        o = run_oracle(inp)
        if o["timeout"] or not o["solvable"] or not ORA.validate(got["placements"], inp):
            errs.append("placed result failed independent oracle validation")
    if got["kind"] == "unsolvable":
        o = run_oracle(inp)
        if o["timeout"] or o["solvable"]:
            errs.append("unsolvable result contradicted by oracle")
    return errs


# ---------------------------------------------------------------- 手工构造用例（curated）

def curated_cases():
    """返回 [(category, caseId, title, input, hand_asserts)]。
    hand_asserts: 对参考实现结果的手工断言，生成期先验证再冻结。"""
    cases = []

    def T(i, status="ACTIVE"):
        return {"id": f"T{i}", "status": status}

    def R(i, cap, rtype, status="ACTIVE"):
        return {"id": f"R{i}", "capacity": cap, "type": rtype, "status": status}

    def C(i, t, n, h, rtype, ws=1, we=16, term="S1"):
        return {"id": f"C{i}", "teacherId": t, "studentCount": n, "weeklyHours": h,
                "roomType": rtype, "weekStart": ws, "weekEnd": we, "termId": term}

    def EX(t, r, day, s, e, ws=1, we=16, term="S1"):
        return {"teacherId": t, "classroomId": r, "weekDay": day,
                "startSlot": s, "endSlot": e, "weekStart": ws, "weekEnd": we, "termId": term}

    def ONLY(t, days):
        return {"ruleType": "TEACHER_ONLY_AVAILABLE", "targetId": t, "weekDays": days}

    # ---- docs/02 三场景（验收标准 4：落位与节点数必须一致） ----
    inp = default_input()
    inp["rooms"] = [R(1, 30, "NORMAL"), R(2, 120, "TIERED"), R(3, 40, "LAB")]
    inp["courses"] = [C(1, "T1", 60, 4, "TIERED"), C(2, "T2", 35, 4, "LAB"),
                      C(3, "T2", 30, 2, "NORMAL")]
    cases.append(("normal", "doc-8.1", "docs/02 §8.1 常规：贪心一次成功", inp,
                  {"kind": "placed", "backtrackUsed": False, "nodesExact": 0,
                   "placements": [("C1", "T1", "R2", 1, 1, 2), ("C1", "T1", "R2", 2, 1, 2),
                                  ("C2", "T2", "R3", 1, 1, 2), ("C2", "T2", "R3", 2, 1, 2),
                                  ("C3", "T2", "R1", 1, 3, 4)]}))

    inp = default_input()
    inp["rooms"] = [R(1, 60, "NORMAL"), R(2, 100, "TIERED")]
    inp["courses"] = [C(1, "T1", 60, 4, "NORMAL"), C(2, "T2", 55, 4, "NORMAL")]
    inp["constraints"] = [ONLY("T2", [1])]
    cases.append(("backtrack", "doc-8.2", "docs/02 §8.2 贪心失败→回溯 105 节点救回", inp,
                  {"kind": "placed", "backtrackUsed": True, "nodesExact": 105,
                   "placements": [("C1", "T1", "R1", 2, 1, 2), ("C1", "T1", "R1", 2, 3, 4),
                                  ("C2", "T2", "R1", 1, 1, 2), ("C2", "T2", "R1", 1, 3, 4)]}))

    inp = default_input()
    inp["rooms"] = [R(1, 100, "NORMAL")]
    inp["courses"] = [C(1, "T1", 40, 4, "NORMAL"), C(2, "T2", 40, 4, "NORMAL")]
    inp["constraints"] = [ONLY("T1", [1]), ONLY("T2", [1])]
    cases.append(("unsolvable", "doc-8.3", "docs/02 §8.3 无解：6 节点穷举证明", inp,
                  {"kind": "unsolvable", "nodesExact": 6,
                   "unplaced": [("C2", 2), ("C2", 2)],
                   "codesContain": ["ROOM_CONFLICT", "TEACHER_ONLY_AVAILABLE"]}))

    # ---- week 区间部分重叠 ----
    inp = default_input()
    inp["rooms"] = [R(1, 50, "NORMAL")]
    inp["courses"] = [C(1, "T1", 40, 2, "NORMAL", ws=5, we=8)]
    inp["existingSchedules"] = [EX("T1", "R1", 1, 1, 2, ws=1, we=16)]
    # 周 1-16 与 5-8 相交 → day1 s1-2 被占；其余候选全空 → 落 day1 s2-3
    cases.append(("week_overlap", "wkovl-01", "周区间部分重叠(1-16 vs 5-8)：同槽不可复用", inp,
                  {"kind": "placed", "backtrackUsed": False,
                   "placements": [("C1", "T1", "R1", 1, 3, 4)]}))

    inp = default_input()
    inp["rooms"] = [R(1, 50, "NORMAL")]
    inp["courses"] = [C(1, "T1", 40, 2, "NORMAL", ws=9, we=16)]
    inp["existingSchedules"] = [EX("T1", "R1", 1, 1, 2, ws=1, we=8)]
    # 周 1-8 与 9-16 不相交 → 同 day 同槽可复用（唯一索引字符串口径会误判，算法层放行）
    cases.append(("week_overlap", "wkovl-02", "周区间不相交(1-8 vs 9-16)：同槽合法复用", inp,
                  {"kind": "placed", "backtrackUsed": False,
                   "placements": [("C1", "T1", "R1", 1, 1, 2)]}))

    inp = default_input()
    inp["rooms"] = [R(1, 50, "NORMAL")]
    inp["courses"] = [C(1, "T1", 40, 2, "NORMAL", ws=1, we=8),
                      C(2, "T1", 40, 2, "NORMAL", ws=5, we=16)]
    # C1 先排 d1 s1-2(周1-8)；C2(周5-16)与之相交(5-8) → 同槽同日相邻段均被挡，落 d1 s3-4
    cases.append(("week_overlap", "wkovl-03", "两门新课周区间相交(1-8 vs 5-16)：贪心让位", inp,
                  {"kind": "placed", "backtrackUsed": False,
                   "placements": [("C1", "T1", "R1", 1, 1, 2), ("C2", "T1", "R1", 1, 3, 4)]}))

    # ---- 同起始槽 / slot 部分重叠边界 ----
    inp = default_input()
    inp["rooms"] = [R(1, 50, "NORMAL")]
    inp["courses"] = [C(1, "T1", 40, 2, "NORMAL")]
    inp["existingSchedules"] = [EX("T1", "R1", 1, 1, 2)]
    cases.append(("same_start_slot", "ss-01", "同起始槽完全重叠：teacher+room 双冲突", inp,
                  {"kind": "placed", "backtrackUsed": False,
                   "placements": [("C1", "T1", "R1", 1, 3, 4)]}))

    inp = default_input()
    inp["rooms"] = [R(1, 50, "NORMAL")]
    inp["courses"] = [C(1, "T1", 40, 2, "NORMAL")]
    inp["existingSchedules"] = [EX("T1", "R1", 1, 1, 3)]
    # 已占 s1-3：day1 的 s1-2/s2-3/s3-4 全部与之相交（部分重叠逃逸唯一索引的场景）
    cases.append(("same_start_slot", "ss-02", "slot 部分重叠(1-3 vs 2-3/3-4)：整天让位", inp,
                  {"kind": "placed", "backtrackUsed": False,
                   "placements": [("C1", "T1", "R1", 2, 1, 2)]}))

    inp = default_input()
    inp["rooms"] = [R(1, 50, "NORMAL")]
    inp["courses"] = [C(1, "T1", 40, 2, "NORMAL", term="S2")]
    inp["existingSchedules"] = [EX("T1", "R1", 1, 1, 2, term="S1")]
    # 跨学期同槽不冲突（定稿模板 B1 修订）
    cases.append(("same_start_slot", "ss-03", "跨学期同槽：不冲突，原位复用", inp,
                  {"kind": "placed", "backtrackUsed": False,
                   "placements": [("C1", "T1", "R1", 1, 1, 2)]}))

    # ---- R12 教师当日负载上限 ----
    inp = default_input()
    inp["slotsPerDay"] = 6
    inp["rooms"] = [R(1, 200, "NORMAL")]
    inp["courses"] = [C(1, "T1", 30, 8, "NORMAL")]   # 4 课次
    inp["constraints"] = [ONLY("T1", [1, 2])]
    # s2 落 day1 后负载达 4；s3 时 day1 触发 R12(+80) 而 day2(负载2) 不触发 → 推到 day2。
    # 无 R12 时 s3 两侧同分 50 并列取 day1 → 3/1。R12 是 2/2 分布的唯一决定因素。
    cases.append(("normal", "r12-01", "R12 当日负载达上限：第 4 课次被推到次日", inp,
                  {"kind": "placed", "backtrackUsed": False,
                   "placements": [("C1", "T1", "R1", 1, 1, 2), ("C1", "T1", "R1", 2, 1, 2),
                                  ("C1", "T1", "R1", 1, 3, 4), ("C1", "T1", "R1", 2, 3, 4)]}))

    # ---- 状态/容量/类型硬规则 ----
    inp = default_input()
    inp["rooms"] = [R(1, 100, "NORMAL")]
    inp["courses"] = [C(1, "T1", 40, 4, "NORMAL")]
    inp["teachers"] = [T(1, status="INACTIVE")]
    cases.append(("unsolvable", "r5-01", "R5 教师停课：全部课次未落位", inp,
                  {"kind": "unsolvable", "nodesExact": 1, "codes": ["TEACHER_STATUS"]}))

    inp = default_input()
    inp["rooms"] = [R(1, 20, "NORMAL")]
    inp["courses"] = [C(1, "T1", 40, 4, "NORMAL")]
    cases.append(("unsolvable", "r3-01", "R3 容量不足：无可用教室", inp,
                  {"kind": "unsolvable", "nodesExact": 1, "codes": ["ROOM_CAPACITY"]}))

    inp = default_input()
    inp["rooms"] = [R(1, 100, "LAB")]
    inp["courses"] = [C(1, "T1", 40, 4, "NORMAL")]
    cases.append(("unsolvable", "r4-01", "R4 类型严格不匹配", inp,
                  {"kind": "unsolvable", "nodesExact": 1, "codes": ["ROOM_TYPE"]}))

    # ---- 预算耗尽 ----
    inp83 = None  # 供 bud-01 复用 doc-8.3 输入
    for cat, cid, title, c_inp, _ in cases:
        if cid == "doc-8.3":
            inp83 = copy.deepcopy(c_inp)
    inp = copy.deepcopy(inp83)
    inp["budget"]["maxNodes"] = 1
    cases.append(("budget", "bud-01", "预算 maxNodes=1：立即止损，保留贪心部分解", inp,
                  {"kind": "budget_exhausted", "budgetExhausted": True,
                   "nodesMax": 1,
                   "codesContain": ["ROOM_CONFLICT", "TEACHER_ONLY_AVAILABLE"]}))

    inp82 = None
    for cat, cid, title, c_inp, _ in cases:
        if cid == "doc-8.2":
            inp82 = copy.deepcopy(c_inp)
    inp = copy.deepcopy(inp82)
    inp["budget"]["maxNodes"] = 1
    cases.append(("budget", "bud-02", "预算 maxNodes=1（8.2 输入）：贪心部分解兜底", inp,
                  {"kind": "budget_exhausted", "budgetExhausted": True, "nodesMax": 1}))

    inp = default_input()
    inp["slotsPerDay"] = 12
    inp["rooms"] = [R(1, 100, "NORMAL"), R(2, 100, "NORMAL")]
    inp["courses"] = [C(i, "T1", 40, 4, "NORMAL") for i in range(1, 9)]  # 16 课次
    inp["constraints"] = [ONLY("T1", [1, 2])]
    # 供给：教师 day1-2 共 24h < 需求 32h；树规模远超 50000（实测 3s 仅探 ~1 万节点未穷尽）。
    # timeLimitMs 调大到 120s，确保节点预算确定性先触发于 50001（时间限制触发会非确定）。
    inp["budget"] = {"maxNodes": 50000, "timeLimitMs": 120000}
    cases.append(("budget", "bud-prod", "生产预算 MAX_NODES=50000 确定性耗尽", inp,
                  {"kind": "budget_exhausted", "budgetExhausted": True,
                   "nodesExact": 50001, "oracleSkip": True}))

    return cases


def apply_hand_asserts(case, result, asserts):
    errs = []
    if "kind" in asserts and result["kind"] != asserts["kind"]:
        errs.append(f"{case['caseId']}: kind {result['kind']} != {asserts['kind']}")
    if "backtrackUsed" in asserts and result["backtrackUsed"] != asserts["backtrackUsed"]:
        errs.append(f"{case['caseId']}: backtrackUsed mismatch")
    if "nodesExact" in asserts and result["nodesExplored"] != asserts["nodesExact"]:
        errs.append(f"{case['caseId']}: nodes {result['nodesExplored']} != {asserts['nodesExact']}")
    if "budgetExhausted" in asserts and result["budgetExhausted"] != asserts["budgetExhausted"]:
        errs.append(f"{case['caseId']}: budgetExhausted mismatch")
    if "placements" in asserts:
        # 手工断言只写 (courseId, teacherId, classroomId, weekDay, start, end)，
        # 与落位对象前 6 字段对齐比较（week/term 维度由用例输入本身保证）
        got = sorted(pt(p)[:6] for p in result["placements"])
        want = sorted(asserts["placements"])
        if got != want:
            errs.append(f"{case['caseId']}: placements {got} != {want}")
    if "unplaced" in asserts:
        got = sorted((u["courseId"], u["length"]) for u in result["unplacedSessions"])
        if got != sorted(asserts["unplaced"]):
            errs.append(f"{case['caseId']}: unplaced {got} != {asserts['unplaced']}")
    if "codes" in asserts and result["conflictCodes"] != asserts["codes"]:
        errs.append(f"{case['caseId']}: codes {result['conflictCodes']} != {asserts['codes']}")
    if "codesContain" in asserts:
        for code in asserts["codesContain"]:
            if code not in result["conflictCodes"]:
                errs.append(f"{case['caseId']}: codes missing {code}")
    if "daysUsed" in asserts:
        days = sorted({p["weekDay"] for p in result["placements"]})
        if days != asserts["daysUsed"]:
            errs.append(f"{case['caseId']}: daysUsed {days} != {asserts['daysUsed']}")
    if "sessionsPerDay" in asserts:
        for d, n in asserts["sessionsPerDay"].items():
            cnt = sum(1 for p in result["placements"] if p["weekDay"] == d)
            if cnt != n:
                errs.append(f"{case['caseId']}: day{d} sessions {cnt} != {n}")
    if "nodesMax" in asserts and result["nodesExplored"] > asserts["nodesMax"] + 1:
        errs.append(f"{case['caseId']}: nodes {result['nodesExplored']} > {asserts['nodesMax'] + 1}")
    return errs


# ---------------------------------------------------------------- 随机实例生成

def random_instance(rng, force=None):
    inp = default_input()
    inp["slotsPerDay"] = rng.choice([4, 6])
    n_t = rng.randint(1, 3)
    inp["teachers"] = [{"id": f"T{i}",
                        "status": "INACTIVE" if rng.random() < 0.08 else "ACTIVE"}
                       for i in range(1, n_t + 1)]
    n_r = rng.randint(1, 3)
    inp["rooms"] = [{"id": f"R{i}", "capacity": rng.choice([30, 40, 50, 100, 120, 200]),
                     "type": rng.choice(ROOM_TYPES),
                     "status": "MAINTENANCE" if rng.random() < 0.08 else "ACTIVE"}
                    for i in range(1, n_r + 1)]
    n_c = rng.randint(1, 4)
    courses = []
    for i in range(1, n_c + 1):
        courses.append({"id": f"C{i}",
                        "teacherId": rng.choice(inp["teachers"])["id"],
                        "studentCount": rng.choice([20, 30, 40, 50, 60, 80]),
                        "weeklyHours": rng.choice([2, 4]),
                        "roomType": rng.choice(ROOM_TYPES),
                        "weekStart": 1,
                        "weekEnd": rng.choice([8, 16]),
                        "termId": "S2" if rng.random() < 0.15 else "S1"})
    inp["courses"] = courses
    for t in inp["teachers"]:
        if rng.random() < 0.30:
            days = sorted(rng.sample(range(1, 6), rng.randint(1, 4)))
            inp["constraints"].append({"ruleType": "TEACHER_ONLY_AVAILABLE",
                                       "targetId": t["id"], "weekDays": days})
        elif rng.random() < 0.20:
            inp["constraints"].append({"ruleType": "TEACHER_UNAVAILABLE",
                                       "targetId": t["id"],
                                       "weekDays": [rng.randint(1, 5)]})
    for r in inp["rooms"]:
        if rng.random() < 0.15:
            inp["constraints"].append({"ruleType": "ROOM_UNAVAILABLE",
                                       "targetId": r["id"],
                                       "weekDays": [rng.randint(1, 5)]})
    # 已入库排课 0-2 条
    for _ in range(rng.randint(0, 2)):
        t = rng.choice(inp["teachers"])["id"]
        r = rng.choice(inp["rooms"])["id"]
        length = rng.choice([1, 2])
        s = rng.randint(1, inp["slotsPerDay"] - length + 1)
        inp["existingSchedules"].append(
            {"teacherId": t, "classroomId": r, "weekDay": rng.randint(1, 7),
             "startSlot": s, "endSlot": s + length - 1,
             "weekStart": 1, "weekEnd": rng.choice([8, 16]), "termId": "S1"})

    if force == "week_overlap":
        # 保证：存在 (新课, 已排) 周区间部分重叠且 slot 可相交的对
        t = rng.choice(inp["teachers"])["id"]
        room = rng.choice(inp["rooms"])
        length = 2
        s = rng.randint(1, inp["slotsPerDay"] - length + 1)
        inp["existingSchedules"].append(
            {"teacherId": t, "classroomId": room["id"], "weekDay": rng.randint(1, 5),
             "startSlot": s, "endSlot": s + length - 1,
             "weekStart": 1, "weekEnd": rng.choice([16, 8]), "termId": "S1"})
        victim = rng.choice(inp["courses"])
        victim["teacherId"] = t
        victim["weekStart"] = rng.choice([2, 5])
        victim["weekEnd"] = rng.choice([8, 12])   # 与已排 1-8/1-16 部分重叠
        if victim["weekStart"] >= victim["weekEnd"]:
            victim["weekStart"], victim["weekEnd"] = 2, 8
    elif force == "same_start_slot":
        # 保证：存在同起始槽(slot start 相同)的 (新课, 已排) 对，同学期
        t = rng.choice(inp["teachers"])["id"]
        room = rng.choice(inp["rooms"])
        inp["existingSchedules"].append(
            {"teacherId": t, "classroomId": room["id"], "weekDay": rng.randint(1, 5),
             "startSlot": 1, "endSlot": rng.choice([1, 2, 3]),
             "weekStart": 1, "weekEnd": 16, "termId": "S1"})
        victim = rng.choice(inp["courses"])
        victim["teacherId"] = t
        victim["weeklyHours"] = 2
        victim["weekStart"], victim["weekEnd"], victim["termId"] = 1, 16, "S1"
    return inp


def forced_backtrack_instance(rng):
    """专造「贪心失败→回溯救回」实例（doc-8.2 同款结构，参数随机化）：
    大班课(人数多、先排)占 day1 s1-2 与 day2；小班课(2h 单课次)教师仅 day1、
    唯一 NORMAL 教室，day1 三个起点分别被大班课/已排 schedule/部分重叠占住
    → 贪心必然失败；回溯把大班课挪到 day2 后小班课落 day1 s1-2 → 必然可解。"""
    inp = default_input()
    big_n = rng.choice([45, 50, 55])
    small_n = big_n - rng.choice([5, 10])
    inp["rooms"] = [{"id": "R1", "capacity": rng.randint(big_n, 70),
                     "type": "NORMAL", "status": "ACTIVE"},
                    {"id": "R2", "capacity": 100, "type": "TIERED", "status": "ACTIVE"}]
    inp["teachers"] = [{"id": "T1", "status": "ACTIVE"},
                       {"id": "T2", "status": "ACTIVE"},
                       {"id": "T3", "status": "ACTIVE"}]
    inp["courses"] = [
        {"id": "C1", "teacherId": "T1", "studentCount": big_n, "weeklyHours": 4,
         "roomType": "NORMAL", "weekStart": 1, "weekEnd": 16, "termId": "S1"},
        {"id": "C2", "teacherId": "T2", "studentCount": small_n, "weeklyHours": 2,
         "roomType": "NORMAL", "weekStart": 1, "weekEnd": 16, "termId": "S1"},
    ]
    inp["constraints"] = [{"ruleType": "TEACHER_ONLY_AVAILABLE",
                           "targetId": "T2", "weekDays": [1]}]
    inp["existingSchedules"] = [{"teacherId": "T3", "classroomId": "R1",
                                 "weekDay": 1, "startSlot": 3, "endSlot": 4,
                                 "weekStart": 1, "weekEnd": 16, "termId": "S1"}]
    return inp




STATS = {"oracle_timeout": 0, "not_comparable": 0, "agreement_fail": 0}


def try_freeze(category, case_id, title, inp, note_oracle=False):
    """跑 ref + oracle，一致才冻结成用例；返回 case dict 或 None。"""
    result = run_ref(inp)
    if result["kind"] == "budget_exhausted":
        STATS["not_comparable"] += 1
        return None
    ok, o, note = cross_check(inp, result)
    if ok is None:
        STATS["oracle_timeout"] += 1
        return None
    if not ok:
        STATS["agreement_fail"] += 1
        print(f"[AGREEMENT-FAIL] {case_id}: {note}", file=sys.stderr)
        print(json.dumps({"input": inp, "ref": result, "oracle": o},
                         ensure_ascii=False, indent=1), file=sys.stderr)
        raise SystemExit(2)   # 双实现对拍不一致属于真 bug，不允许带病冻结
    case = {"caseId": case_id, "category": category, "title": title,
            "input": inp, "expected": freeze_expected(inp, result)}
    if note_oracle:
        case["oracleWitness"] = o["witness"]
    return case


# ---------------------------------------------------------------- 子命令

def cmd_generate():
    os.makedirs(CASE_DIR, exist_ok=True)
    all_cases = []
    # 1) curated：先手工断言，再对拍冻结
    for cat, cid, title, inp, asserts in curated_cases():
        result = run_ref(inp)
        errs = apply_hand_asserts({"caseId": cid}, result, asserts)
        if errs:
            print("\n".join(errs), file=sys.stderr)
            raise SystemExit(2)
        skip_oracle = asserts.get("oracleSkip", False) or result["kind"] == "budget_exhausted"
        case = None
        if skip_oracle:
            case = {"caseId": cid, "category": cat, "title": title,
                    "input": inp, "expected": freeze_expected(inp, result)}
        else:
            case = try_freeze(cat, cid, title, inp)
            if case is None:
                raise SystemExit(f"{cid}: oracle 无法对拍且未标注 oracleSkip")
        case["title"] = title
        all_cases.append(case)

    # 2) 随机补齐到每类目标数
    rng = random.Random(20261201)          # 固定种子，可复跑
    by_cat = {c: len([x for x in all_cases if x["category"] == c]) for c in CATEGORIES}
    greedy_fail_pool = []
    seq = {c: by_cat[c] for c in CATEGORIES}
    seed_no = 0
    # budget 类不在此循环填充（循环后从贪心失败池克隆注入 maxNodes=1）
    while any(seq[c] < PER_CATEGORY_TARGET for c in CATEGORIES if c != "budget"):
        seed_no += 1
        pending = [c for c in CATEGORIES if seq[c] < PER_CATEGORY_TARGET]
        force = None
        for pref in ("week_overlap", "same_start_slot"):
            if pref in pending:
                force = pref
                break
        if force is None and "backtrack" in pending:
            # 自然命中仅 ~0.1%，backtrack 类用专用模板生成
            inp = forced_backtrack_instance(rng)
        else:
            inp = random_instance(rng, force=force)
        result = run_ref(inp)
        g = REF.norm_input(copy.deepcopy(inp))
        _, unplaced = REF.greedy(g)
        if len(unplaced) > 0:
            greedy_fail_pool.append(copy.deepcopy(inp))
        kind = result["kind"]
        cat = None
        if kind == "placed" and not result["backtrackUsed"] and \
                ("normal" in pending or force in ("week_overlap", "same_start_slot")):
            cat = "week_overlap" if force == "week_overlap" else \
                  "same_start_slot" if force == "same_start_slot" else "normal"
        elif kind == "placed" and result["backtrackUsed"] and "backtrack" in pending:
            cat = "backtrack"
        elif kind == "unsolvable":
            cat = "unsolvable" if "unsolvable" in pending else \
                  ("week_overlap" if force == "week_overlap" and "week_overlap" in pending else
                   ("same_start_slot" if force == "same_start_slot" and "same_start_slot" in pending else None))
        if cat is None or seq[cat] >= PER_CATEGORY_TARGET:
            if seed_no > 20000:
                raise SystemExit("随机生成配额未能在尝试上限内满足，请调整生成参数")
            continue
        case_id = f"{cat}-{seq[cat] + 1:03d}-r"
        case = try_freeze(cat, case_id, f"随机实例(seed偏移{seed_no})", inp)
        if case is not None:
            all_cases.append(case)
            seq[cat] += 1

    # 3) budget 类：从贪心失败池克隆，注入 maxNodes=1
    pool_idx = 0
    while seq["budget"] < PER_CATEGORY_TARGET:
        if pool_idx >= len(greedy_fail_pool):
            inp = random_instance(random.Random(900000 + pool_idx))
            g = REF.norm_input(copy.deepcopy(inp))
            _, unplaced = REF.greedy(g)
            if len(unplaced) == 0:
                pool_idx += 1
                continue
            greedy_fail_pool.append(copy.deepcopy(inp))
        base = greedy_fail_pool[pool_idx]
        pool_idx += 1
        inp = copy.deepcopy(base)
        inp["budget"] = {"maxNodes": 1, "timeLimitMs": None}
        result = run_ref(inp)
        if result["kind"] != "budget_exhausted" or not result["budgetExhausted"]:
            continue
        seq["budget"] += 1
        case_id = f"budget-{seq['budget']:03d}-r"
        case = {"caseId": case_id, "category": "budget",
                "title": "随机实例注入 maxNodes=1：预算耗尽兜底",
                "input": inp, "expected": freeze_expected(inp, result)}
        case["expected"]["nodesMax"] = 1
        all_cases.append(case)

    # 4) budget 期望补 nodesMax；写盘
    for case in all_cases:
        if case["category"] == "budget":
            case["expected"].setdefault("nodesMax", case["input"]["budget"]["maxNodes"])
    order = {c: i for i, c in enumerate(CATEGORIES)}
    all_cases.sort(key=lambda x: (order[x["category"]], x["caseId"]))
    for case in all_cases:
        path = os.path.join(CASE_DIR, f"{case['caseId']}.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump(case, f, ensure_ascii=False, indent=2)
            f.write("\n")
    counts = {c: sum(1 for x in all_cases if x["category"] == c) for c in CATEGORIES}
    print(f"生成用例 {len(all_cases)} 条 → cases/；分类计数: {counts}")
    print(f"跳过统计: {STATS}")
    return counts


def cmd_verify():
    files = sorted(f for f in os.listdir(CASE_DIR) if f.endswith(".json"))
    bad = 0
    for fn in files:
        with open(os.path.join(CASE_DIR, fn), encoding="utf-8") as f:
            case = json.load(f)
        errs = assert_case(case)
        if errs:
            bad += 1
            print(f"[FAIL] {fn}: {'; '.join(errs)}")
        else:
            print(f"[OK]   {fn} ({case['category']})")
    print(f"verify: {len(files)} 用例, 失败 {bad}")
    sys.exit(1 if bad else 0)


def cmd_cross(n):
    rng = random.Random(777001)
    agree = disagree = timeout = skipped = 0
    seed_no = 0
    disagreements = []
    while agree + disagree < n and seed_no < n * 20:
        seed_no += 1
        inp = random_instance(rng)
        result = run_ref(inp)
        if result["kind"] == "budget_exhausted":
            skipped += 1
            continue
        ok, o, note = cross_check(inp, result)
        if ok is None:
            timeout += 1
            continue
        if ok:
            agree += 1
        else:
            disagree += 1
            disagreements.append({"note": note, "input": inp,
                                  "refKind": result["kind"], "oracle": o})
    print(f"对拍完成: 一致 {agree} / 不一致 {disagree} / oracle超时跳过 {timeout} / "
          f"不可比跳过 {skipped}")
    for d in disagreements[:5]:
        print("不一致反例:", json.dumps(d, ensure_ascii=False)[:2000])
    sys.exit(1 if disagree else 0)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("command", choices=["generate", "verify", "cross"])
    ap.add_argument("n", nargs="?", type=int, default=600, help="cross 实例数")
    args = ap.parse_args()
    if args.command == "generate":
        cmd_generate()
    elif args.command == "verify":
        cmd_verify()
    else:
        cmd_cross(args.n)


if __name__ == "__main__":
    main()


