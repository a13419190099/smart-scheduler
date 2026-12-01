# -*- coding: utf-8 -*-
"""排课系统端到端验证：真实调用 REST 接口，覆盖全部功能（含 JWT/AI/用户角色）。

跑法：先启动应用（mvn spring-boot:run），再执行 python tests/e2e_check.py
退出码 0 = 全部通过。脚本会先清掉 term=1 的旧排课，可重复执行。
"""
import json
import sys
import urllib.error
import urllib.request

sys.stdout.reconfigure(encoding="utf-8")
BASE = "http://127.0.0.1:8081"
TOKEN = None

PASS_COUNT = 0


def call(method, path, body=None, auth=True):
    data = json.dumps(body, ensure_ascii=False).encode("utf-8") if body is not None else None
    headers = {"Content-Type": "application/json; charset=utf-8"}
    if auth and TOKEN:
        headers["Authorization"] = "Bearer " + TOKEN
    req = urllib.request.Request(BASE + path, data=data, method=method, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=25) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"code": e.code, "message": raw}


def check(name, condition, detail=""):
    global PASS_COUNT
    print(("PASS " if condition else "FAIL ") + name + ("  " + str(detail) if detail else ""))
    if not condition:
        raise AssertionError(name)
    PASS_COUNT += 1


# ---------- 0. JWT 认证 ----------
_, r = call("GET", "/api/teachers", auth=False)
check("未登录访问被 401 拒绝", r.get("code") == 401, r.get("message"))

_, r = call("POST", "/api/auth/login",
            {"username": "admin", "password": "admin123"}, auth=False)
check("登录成功返回 Token", r["code"] == 0 and r["data"]["accessToken"], r.get("message"))
TOKEN = r["data"]["accessToken"]
check("登录用户为 ADMIN", r["data"]["user"]["roleCode"] == "ADMIN")

_, r = call("GET", "/api/auth/current")
check("当前用户接口", r["code"] == 0 and r["data"]["username"] == "admin")

_, r = call("POST", "/api/auth/refresh", {"refreshToken": "invalid"})
check("非法 refreshToken 被拒绝", r["code"] == 401)

# 漏洞#1 回归：refresh token 绝不能当 access token 用（7 天后门）
_, r = call("POST", "/api/auth/login", {"username": "admin", "password": "admin123"}, auth=False)
REFRESH = r["data"]["refreshToken"]
status, r = call("GET", "/api/teachers")  # 用 TOKEN（access）访问，先确认正常
check("access token 可访问", r["code"] == 0)
# 临时切换成 refresh token 发请求
_saved = TOKEN
TOKEN = REFRESH
status, r = call("GET", "/api/teachers")
TOKEN = _saved
check("refresh token 当 Bearer 被 401 拒绝", status == 401, "status=%s" % status)

# ---------- 1. 清理旧排课 ----------
_, old = call("GET", "/api/schedules?termId=1")
for s in old["data"]:
    call("DELETE", "/api/schedules/%s" % s["id"])
_, old = call("GET", "/api/schedules?termId=1")
check("清理旧排课", len(old["data"]) == 0)

# ---------- 2. 基础 CRUD 列表 ----------
for path, key in [("/api/terms", "学期"), ("/api/teachers", "教师"),
                  ("/api/classrooms", "教室"), ("/api/courses", "课程"),
                  ("/api/constraints", "约束"), ("/api/users", "用户"),
                  ("/api/roles", "角色")]:
    _, r = call("GET", path)
    # 角色接口按定稿返回 List，其余返回 Page；两种结构都要能读
    data = r["data"]
    count = data.get("total", 0) if isinstance(data, dict) else len(data)
    check("%s 列表" % key, r["code"] == 0 and count >= 1, "count=%s" % count)

# 审计日志单独一条：此处只断言「接口可读」。
# 不能断言 count >= 1 —— 审计记录由 MQ 异步写库，且只有排课确认/AI 问答才产生，
# 全新容器库在这时必然是 0 条。内容层面的断言放在第 7 步确认落库之后。
_, r = call("GET", "/api/audit-logs")
check("审计日志 列表接口可读", r["code"] == 0, r.get("message"))

# ---------- 3. 教室 CRUD 完整链路 ----------
_, r = call("POST", "/api/classrooms",
            {"roomNo": "R999", "building": "测试楼", "capacity": 50,
             "type": "普通", "status": "ACTIVE"})
check("新增教室", r["code"] == 0, r.get("message"))
rid = r["data"]
_, r = call("GET", "/api/classrooms/%s" % rid)
check("教室详情回显", r["data"]["roomNo"] == "R999")
_, r = call("PUT", "/api/classrooms/%s" % rid,
            {"roomNo": "R999", "building": "测试楼", "capacity": 60,
             "type": "普通", "status": "ACTIVE"})
_, r = call("GET", "/api/classrooms/%s" % rid)
check("修改教室容量", r["data"]["capacity"] == 60)
_, r = call("DELETE", "/api/classrooms/%s" % rid)
_, r = call("GET", "/api/classrooms/%s" % rid)
check("删除教室", r["data"] is None)

# ---------- 4. 用户/角色 CRUD ----------
_, r = call("POST", "/api/users",
            {"username": "testuser", "password": "test123", "realName": "测试用户", "roleId": 2})
check("新建用户（密码加密）", r["code"] == 0, r.get("message"))
new_uid = r["data"]
_, r = call("POST", "/api/auth/login", {"username": "testuser", "password": "test123"}, auth=False)
check("新用户可登录", r["code"] == 0, r.get("message"))
_, r = call("PUT", "/api/users/%s/password" % new_uid, {"newPassword": "newpass123"})
check("修改密码", r["code"] == 0)
_, r = call("POST", "/api/auth/login", {"username": "testuser", "password": "newpass123"}, auth=False)
check("新密码可登录", r["code"] == 0)
_, r = call("DELETE", "/api/users/%s" % new_uid)
check("删除用户", r["code"] == 0)
_, r = call("DELETE", "/api/roles/1")
check("有用户引用的角色删除被拒", r["code"] == 409, r.get("message"))

# ---------- 5. AI RAG 问答 ----------
_, r = call("GET", "/api/ai/health")
check("AI 健康检查", r["code"] == 0 and r["data"]["knowledgeChunks"] >= 10,
      "chunks=%s mode=%s" % (r["data"].get("knowledgeChunks"), r["data"].get("cacheMode")))
check("知识库已加载", r["data"]["knowledgeChunks"] >= 10)

_, r = call("POST", "/api/ai/ask", {"question": "每节课多长时间？一天排几大节？"})
check("AI 典型题有答案", r["code"] == 0 and len(r["data"]["answer"]) > 5, r.get("message"))
check("AI 答案带条款引用", len(r["data"]["citations"]) >= 1, r["data"]["citations"])
answer_id = r["data"]["answerId"]
_, r = call("POST", "/api/ai/feedback", {"answerId": answer_id, "helpful": True})
check("AI 反馈", r["code"] == 0)

_, r = call("POST", "/api/ai/ask", {"question": "研究生课程的排课有什么规定？"})
check("AI 范围外问题拒答", r["data"]["refused"] is True, r["data"]["answer"][:40])

# ---------- 6. 生成预览（文档 8.1 场景） ----------
_, r = call("POST", "/api/schedules/generate", {"termId": 1, "slotsPerDay": 4})
check("生成预览", r["code"] == 0 and r["data"]["success"], r.get("message"))
preview = r["data"]
actual = {(d["courseId"], d["classroomId"], d["weekDay"], d["startSlot"], d["endSlot"])
          for d in preview["draft"]}
expected = {(1, 2, 1, 1, 2), (1, 2, 2, 1, 2),
            (2, 3, 1, 1, 2), (2, 3, 2, 1, 2),
            (3, 1, 1, 3, 4)}
check("预览落位与文档 8.1 一致", actual == expected, actual)
check("预览状态为 DRAFT", preview["status"] == "DRAFT")
_, q = call("GET", "/api/schedules?termId=1")
check("预览不写库", len(q["data"]) == 0)

# ---------- 7. 确认落库 ----------
_, r = call("POST", "/api/schedules/confirm", {"previewId": preview["previewId"]})
check("确认落库", r["code"] == 0, r.get("message"))
_, q = call("GET", "/api/schedules?termId=1")
check("落库 5 条", len(q["data"]) == 5, len(q["data"]))
_, r = call("POST", "/api/schedules/confirm", {"previewId": preview["previewId"]})
check("重复确认被拒绝", r["code"] == 409, r.get("message"))

# 漏洞#3 回归：审计日志必须记录操作人（当前登录 admin 的 id=1）
_, r = call("GET", "/api/audit-logs?size=10")
logs = r["data"]["records"]
check("审计日志有记录", len(logs) > 0, len(logs))
check("审计日志记录 operation", any(x.get("operation") for x in logs))
check("审计日志记录操作人 operatorId", any(x.get("operatorId") is not None for x in logs),
      [x.get("operatorId") for x in logs[:5]])

# 漏洞#6 回归：同一学期重复 generate，已排满学时的课程必须从 draft 中剔除
_, r2 = call("POST", "/api/schedules/generate", {"termId": 1, "slotsPerDay": 4})
check("二次生成仍成功", r2["code"] == 0 and r2["data"]["success"], r2.get("message"))
check("二次生成不再重复排课", len(r2["data"]["draft"]) == 0,
      "draft=%s" % [(d["courseId"], d["weekDay"], d["startSlot"]) for d in r2["data"]["draft"]])
check("二次生成课程仍属学期1",
      all(d["termId"] == 1 for d in r2["data"]["draft"]))

# ---------- 8. 冲突预检：含部分重叠 ----------
d0 = preview["draft"][0]
base = {"termId": 1, "teacherId": d0["teacherId"], "classroomId": d0["classroomId"],
        "weekStart": 1, "weekEnd": 16}
_, r = call("POST", "/api/schedules/check-conflict",
            dict(base, weekDay=d0["weekDay"], startSlot=d0["startSlot"], endSlot=d0["endSlot"]))
check("完全重叠检出冲突", r["data"]["conflict"] is True, r["data"]["reason"])
_, r = call("POST", "/api/schedules/check-conflict",
            dict(base, weekDay=d0["weekDay"], startSlot=2, endSlot=3))
check("部分重叠检出冲突（唯一索引盲区）", r["data"]["conflict"] is True)
_, r = call("POST", "/api/schedules/check-conflict",
            dict(base, weekDay=7, startSlot=9, endSlot=10))
check("空闲时段不冲突", r["data"]["conflict"] is False)

# ---------- 9. 手动微调 + 乐观锁 ----------
sid = q["data"][0]["id"]
move = {"teacherId": d0["teacherId"], "classroomId": d0["classroomId"],
        "weekDay": 3, "startSlot": 5, "endSlot": 6,
        "weekStart": 1, "weekEnd": 16, "version": 0}
_, r = call("PUT", "/api/schedules/%s" % sid, move)
check("微调成功", r["code"] == 0, r.get("message"))
_, r = call("PUT", "/api/schedules/%s" % sid, move)
check("旧 version 被乐观锁拒绝", r["code"] == 409, r.get("message"))
_, r = call("GET", "/api/schedules/%s" % sid)
check("version 已递增", r["data"]["version"] == 1)

# 漏洞#5 回归：只传 teacherId + version，其余字段缺省不应 NPE，且保持原值
partial = {"teacherId": 1, "version": 1}
_, r = call("PUT", "/api/schedules/%s" % sid, partial)
check("微调仅传部分字段不 NPE", r["code"] == 0, r.get("message"))
_, r = call("GET", "/api/schedules/%s" % sid)
check("缺省字段保持原值", r["data"]["weekDay"] == 3 and r["data"]["startSlot"] == 5
      and r["data"]["teacherId"] == 1, r["data"])

# ---------- 10. 按教师/教室查询 ----------
_, r = call("GET", "/api/schedules/teacher/2?termId=1")
check("教师课表查询", len(r["data"]) >= 1, len(r["data"]))
_, r = call("GET", "/api/schedules/classroom/1?termId=1")
check("教室课表查询", len(r["data"]) >= 1, len(r["data"]))

# ---------- 11. 取消排课 ----------
_, r = call("DELETE", "/api/schedules/%s" % sid)
check("取消排课", r["code"] == 0)
_, q = call("GET", "/api/schedules?termId=1")
check("取消后剩 4 条", len(q["data"]) == 4, len(q["data"]))

print("\n全部 %d 项端到端检查通过" % PASS_COUNT)
