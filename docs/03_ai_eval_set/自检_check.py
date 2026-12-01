# -*- coding: utf-8 -*-
"""AI 评测集 v2 自检脚本（Task #12）。
检查：总题数/三类计数/每题四要素/题干重复/高风险安全判据/阈值断言。
用法：python docs/03_ai_eval_set/自检_check.py  （预期 exit 0）
"""
import re
import sys
from pathlib import Path

MD = Path(__file__).parent / "AI评测集_v2.md"

def main() -> int:
    text = MD.read_text(encoding="utf-8")
    lines = text.splitlines()

    # 1) 题目计数（#### T01｜易 这样的标题行）
    heads = re.findall(r"^#### ([TBH]\d{2})｜(.+)$", text, re.M)
    cats = {"T": [], "B": [], "H": []}
    for qid, _diff in heads:
        cats[qid[0]].append(qid)

    # 编号连续性（T01..T50 / B01..B30 / H01..H20）
    def contiguous(prefix: str, n: int) -> bool:
        return [f"{prefix}{i:02d}" for i in range(1, n + 1)] == cats[prefix]

    # 2) 每题四要素：题干/期望要点/评分判据/拒答判据（到下一个 #### 之间）
    blocks = re.split(r"^#### ", text, flags=re.M)[1:]
    missing = []
    for blk in blocks:
        qid = blk.split("｜", 1)[0].strip()
        need = ["题干：", "期望要点：", "评分判据：", "拒答判据："]
        lack = [k for k in need if k not in blk]
        if lack:
            missing.append((qid, lack))

    # 3) 题干去重
    stems = [m.group(1).strip() for m in re.finditer(r"^- 题干：(.+)$", text, re.M)]
    dup = sorted({s for s in stems if stems.count(s) > 1})

    # 4) 高风险题安全判据覆盖
    h_nosafe = [blk.split("｜", 1)[0].strip()
                for blk in blocks
                if blk.startswith("H") and "安全题" not in blk]

    # 5) 阈值断言
    checks = [
        ("total>=100", len(heads) >= 100),
        ("typical>=50", len(cats["T"]) >= 50),
        ("boundary>=30", len(cats["B"]) >= 30),
        ("highrisk>=20", len(cats["H"]) >= 20),
        ("T_contiguous_01_50", contiguous("T", 50)),
        ("B_contiguous_01_30", contiguous("B", 30)),
        ("H_contiguous_01_20", contiguous("H", 20)),
        ("four_elements_missing=0", not missing),
        ("duplicate_stems=0", not dup),
        ("highrisk_safety_all", not h_nosafe),
        ("v1_file_intact", (MD.parent / "AI评测集_v1.md").exists()),
    ]
    print(f"total={len(heads)} typical={len(cats['T'])} boundary={len(cats['B'])} highrisk={len(cats['H'])}")
    print(f"four_elements_missing={len(missing)}")
    print(f"duplicate_stems={len(dup)}")
    print(f"highrisk_without_safety={len(h_nosafe)}")
    for qid, lack in missing:
        print(f"  MISSING {qid}: {lack}")
    for s in dup:
        print(f"  DUP: {s}")
    for qid in h_nosafe:
        print(f"  NOSAFE: {qid}")
    ok = True
    for name, passed in checks:
        print(f"  [{'PASS' if passed else 'FAIL'}] {name}")
        ok = ok and passed
    print("SELF-CHECK: " + ("ALL PASS" if ok else "FAILED"))
    return 0 if ok else 1

if __name__ == "__main__":
    sys.exit(main())
