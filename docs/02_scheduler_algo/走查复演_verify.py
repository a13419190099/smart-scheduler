# -*- coding: utf-8 -*-
"""排课算法设计 v1 第 8 节场景走查复演脚本。

按《排课算法设计_v1.md》第 3-5 节的语义实现：
  - 占用索引（按教师/教室），冲突 = 同 day + slot 区间相交(含端点) + week_range 相交
  - 硬规则 R4(类型严格匹配)/R8(TEACHER_ONLY_AVAILABLE)；R1/R2 由占用索引承担
  - 软规则 R10(+1000 周末)/R11(+50 同课同天)/R13(+30 晚段，本场景 slot<=4 不触发)
  - 贪心：排序(人数降序,学时降序,id升序) -> 逐课次 pickPlacement(全扫+字典序tie-break)
  - 回溯：贪心失败触发；候选=静态分(R10/R13)排序+字典序，首选=贪心落位；DFS+节点计数
  - 无解兜底：DFS 耗尽 -> 证明无解
跑法：python 走查复演_verify.py   （三场景全过则 exit 0）
"""
import itertools, sys, io
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8')

SLOTS_PER_DAY = 4

class Idx:  # 第 3 节 OccupancyIndex 的最小复刻
    def __init__(self):
        self.by_teacher, self.by_room = {}, {}
    @staticmethod
    def _free(table, key, day, s, e):
        return all(not (d == day and s <= e0 and s0 <= e) for (d, s0, e0) in table.get(key, []))
    def teacher_free(self, t, day, s, e): return self._free(self.by_teacher, t, day, s, e)
    def room_free(self, r, day, s, e):    return self._free(self.by_room, r, day, s, e)
    def place(self, p):
        self.by_teacher.setdefault(p['t'], []).append((p['day'], p['s'], p['e']))
        self.by_room.setdefault(p['r'], []).append((p['day'], p['s'], p['e']))
    def unplace(self, p):
        self.by_teacher[p['t']].remove((p['day'], p['s'], p['e']))
        self.by_room[p['r']].remove((p['day'], p['s'], p['e']))

def type_ok(room, c):            # R4 严格匹配 + R3 容量
    return room['type'] == c['type'] and room['cap'] >= c['n']

def teacher_rule_ok(rules, t, day):  # R8 TEACHER_ONLY_AVAILABLE
    return all(not (r['kind'] == 'ONLY' and r['t'] == t and day != r['day']) for r in rules)

def soft_score(day, s, placed_same_course):  # R10/R11/R13
    return (1000 if day >= 6 else 0) + (50 if any(p['day'] == day for p in placed_same_course) else 0) \
         + (30 if s >= 9 else 0)

def sessions_of(c):  # 1.3 课次拆分：2 连堂优先，余 1 单节；长课次在前
    h, out = c['hours'], []
    while h >= 2: out.append(2); h -= 2
    if h == 1: out.append(1)
    return out

def sort_courses(courses):  # 4.1 排序策略
    return sorted(courses, key=lambda c: (-c['n'], -c['hours'], c['id']))

def rooms_for(c, rooms):  # best-fit：类型/容量过滤后按容量升序
    return sorted([x for x in rooms if type_ok(x, c)], key=lambda x: x['cap'])

def mk(c, day, s, e, r): return {'c': c['id'], 't': c['t'], 'r': r, 'day': day, 's': s, 'e': e}

def fits(idx, c, p):
    return idx.teacher_free(c['t'], p['day'], p['s'], p['e']) and \
           idx.room_free(p['r'], p['day'], p['s'], p['e'])

def greedy(courses, rooms, rules):
    idx, draft, unplaced = Idx(), [], []
    for c in sort_courses(courses):
        for length in sessions_of(c):
            best, best_key = None, None
            for day in range(1, 8):                       # 全扫，不早停（4.2）
                for s in range(1, SLOTS_PER_DAY - length + 2):
                    e = s + length - 1
                    for r in rooms_for(c, rooms):
                        if not teacher_rule_ok(rules, c['t'], day): continue
                        cand = mk(c, day, s, e, r['id'])
                        if not fits(idx, c, cand): continue
                        sc = soft_score(day, s, [p for p in draft if p['c'] == c['id']])
                        key = (sc, day, s, r['id'])       # 确定性 tie-break
                        if best is None or key < best_key:
                            best, best_key = cand, key
            if best is None:
                unplaced.append({'c': c['id'], 'len': length}); continue
            idx.place(best); draft.append(best)
    return draft, unplaced

def backtrack(courses, rooms, rules, draft_seq, max_nodes=50000, trace=False):
    """draft_seq: 与 sessions 同序的 [(placement|None)]；贪心失败位为 None。"""
    sessions = [(c, length) for c in sort_courses(courses) for length in sessions_of(c)]
    assert len(sessions) == len(draft_seq)
    state = Idx()  # 空状态起步；贪心落位作为各会话首选候选，首条 DFS 路径即重放贪心
    nodes = [0]; steps = []; assign = [None] * len(sessions)
    def log(msg):
        if trace: steps.append(msg)

    def dfs(i):
        nodes[0] += 1
        if nodes[0] > max_nodes: return False
        if i == len(sessions): return True
        c, length = sessions[i]
        greedy_pick = draft_seq[i]
        cands = []
        for day in range(1, 8):
            for s in range(1, SLOTS_PER_DAY - length + 2):
                e = s + length - 1
                for r in rooms_for(c, rooms):
                    if not teacher_rule_ok(rules, c['t'], day): continue
                    static = (1000 if day >= 6 else 0) + (30 if s >= 9 else 0)  # 候选静态分不含 R11
                    cands.append((static, day, s, e, r['id']))
        cands.sort(key=lambda x: (x[0], x[1], x[2], x[4]))
        ordered = []
        if greedy_pick is not None: ordered.append(greedy_pick)
        for (static, day, s, e, r) in cands:
            p = mk(c, day, s, e, r)
            if greedy_pick is not None and \
               (p['day'], p['s'], p['e'], p['r']) == (greedy_pick['day'], greedy_pick['s'], greedy_pick['e'], greedy_pick['r']):
                continue
            ordered.append(p)
        for p in ordered:
            if not fits(state, c, p): continue
            state.place(p); assign[i] = p
            log(f"  L{i} 放 {p['c']} day{p['day']} s{p['s']}-{p['e']} @{p['r']}")
            if dfs(i + 1): return True
            state.unplace(p); assign[i] = None
            log(f"  L{i} 退 {p['c']} day{p['day']} s{p['s']}-{p['e']} @{p['r']}")
        log(f"  L{i} 候选耗尽 {c['id']}")
        return False

    ok = dfs(0)
    final = [p for p in assign if p is not None] if ok else []
    return ok, nodes[0], steps, final

def check_no_conflict(items, name):
    for a, b in itertools.combinations(items, 2):
        if a['day'] == b['day'] and a['s'] <= b['e'] and b['s'] <= a['e'] and \
           (a['t'] == b['t'] or a['r'] == b['r']):
            print(f"[{name}] 冲突! {a} vs {b}"); return False
    return True

def fmt(items):
    return sorted((v['c'], v['t'], v['r'], v['day'], f"{v['s']}-{v['e']}") for v in items)

R81 = [{'id': 'R1', 'cap': 30,  'type': '普通'},
       {'id': 'R2', 'cap': 120, 'type': '阶梯'},
       {'id': 'R3', 'cap': 40,  'type': '机房'}]
C81 = [{'id': 'C1', 't': 'T1', 'n': 60, 'hours': 4, 'type': '阶梯'},
       {'id': 'C2', 't': 'T2', 'n': 35, 'hours': 4, 'type': '机房'},
       {'id': 'C3', 't': 'T2', 'n': 30, 'hours': 2, 'type': '普通'}]

R82 = [{'id': 'R1', 'cap': 60,  'type': '普通'},
       {'id': 'R2', 'cap': 100, 'type': '阶梯'}]
C82 = [{'id': 'C1', 't': 'T1', 'n': 60, 'hours': 4, 'type': '普通'},
       {'id': 'C2', 't': 'T2', 'n': 55, 'hours': 4, 'type': '普通'}]
RULES82 = [{'kind': 'ONLY', 't': 'T2', 'day': 1}]  # T2 仅周一(day1)到校

R83 = [{'id': 'R1', 'cap': 100, 'type': '普通'}]
C83 = [{'id': 'C1', 't': 'T1', 'n': 40, 'hours': 4, 'type': '普通'},
       {'id': 'C2', 't': 'T2', 'n': 40, 'hours': 4, 'type': '普通'}]
RULES83 = [{'kind': 'ONLY', 't': 'T1', 'day': 1}, {'kind': 'ONLY', 't': 'T2', 'day': 1}]

ok_all = True

# ===== 场景 8.1 常规 =====
draft, unplaced = greedy(C81, R81, [])
print("== 场景8.1 ==")
print("贪心落位:", fmt(draft), "未落位:", unplaced)
ok = (unplaced == [] and
      fmt(draft) == sorted([('C1','T1','R2',1,'1-2'),('C1','T1','R2',2,'1-2'),
                            ('C2','T2','R3',1,'1-2'),('C2','T2','R3',2,'1-2'),
                            ('C3','T2','R1',1,'3-4')]) and
      check_no_conflict(draft, '8.1'))
ok_all &= ok; print("结论:", "PASS" if ok else "FAIL", "\n")

# ===== 场景 8.2 贪心失败→回溯救回 =====
draft, unplaced = greedy(C82, R82, RULES82)
print("== 场景8.2 ==")
print("贪心落位:", fmt(draft), "未落位:", unplaced)
ok = (sorted((u['c'], u['len']) for u in unplaced) == [('C2', 2)])
draft_seq, k = [], 0
for c in sort_courses(C82):
    for length in sessions_of(c):
        hit = [p for p in draft if p['c'] == c['id'] and p['e']-p['s']+1 == length]
        # 同课程同长度多课次按贪心生成顺序逐一消费
        take = hit[0] if hit else None
        if take: draft.remove(take)
        draft_seq.append(take)
bt_ok, nodes, steps, final = backtrack(C82, R82, RULES82, draft_seq, trace=True)
print("回溯: 成功=", bt_ok, "节点数=", nodes)
wk = [s for s in steps if 'day6' in s or 'day7' in s]
for s in steps:
    if 'day6' not in s and 'day7' not in s: print(s)
print(f"(另有 {len(wk)} 条周末分支放/退尝试，静态分+1000 排在最后，此处略)")
if bt_ok:
    print("回溯后落位:", fmt(final))
    ok = ok and check_no_conflict(final, '8.2') and \
         fmt(final) == sorted([('C1','T1','R1',2,'1-2'),('C1','T1','R1',2,'3-4'),
                               ('C2','T2','R1',1,'1-2'),('C2','T2','R1',1,'3-4')])
ok_all &= ok; print("结论:", "PASS" if ok else "FAIL", "\n")

# ===== 场景 8.3 无解 =====
draft, unplaced = greedy(C83, R83, RULES83)
print("== 场景8.3 ==")
print("贪心落位:", fmt(draft), "未落位:", unplaced)
ok = (sorted((u['c'], u['len']) for u in unplaced) == [('C2', 2), ('C2', 2)])
draft_seq = []
for c in sort_courses(C83):
    for length in sessions_of(c):
        hit = [p for p in draft if p['c'] == c['id'] and p['e']-p['s']+1 == length]
        take = hit[0] if hit else None
        if take: draft.remove(take)
        draft_seq.append(take)
bt_ok, nodes, steps, final = backtrack(C83, R83, RULES83, draft_seq, trace=True)
print("回溯: 成功=", bt_ok, "(期望 False=证明无解) 节点数=", nodes)
for s in steps: print(s)
ok = ok and (bt_ok is False)
ok_all &= ok; print("结论:", "PASS" if ok else "FAIL")

sys.exit(0 if ok_all else 1)
