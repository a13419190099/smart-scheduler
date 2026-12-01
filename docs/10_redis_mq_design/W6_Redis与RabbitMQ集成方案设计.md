# W6：Redis 与 RabbitMQ 集成方案设计

| 版本 | 日期 | 作者 | 变更 |
|---|---|---|---|
| v1 | 2026-12-01 | 玄策 | 首版：覆盖 resultDefinition 全部 7 项产出与 8 项验收标准 |

**上游依赖与版本**：本文引用均核对当前已验收版本——#1 定稿模板（docs/01_arch_review/W4_架构设计模板_定稿.md，已定稿）；#5《W4 实施详细设计》v2.1（docs/05_detail_design/W4_实施详细设计.md，revision 8，白砚已验收）；#6《验收标准与测试方案》v1（docs/06_acceptance/智能排课系统_验收标准与测试方案.md，衡数已验收）。交叉引用只引不复制。

**边界声明**：本卡只出设计文档，不写业务/测试代码，不改 #1/#5/#6。W5/W6 类本期只留接口壳（#5 §7 标注规则：W6＝Redis 缓存深化 + MQ 异步化）。

---

## 1. Redis 场景与键设计

### 1.1 键设计总表（14 个键/场景）

命名规范：`{业务域}:{对象}:{标识}`，全小写，冒号分层，标识用业务主键或 UUID；TTL 写在值旁不写在 key 里；禁止 key 内拼可变排序字段。

| # | 场景 | key 模式 | TTL | 更新时机 | 失效策略 | 一致性说明 |
|---|---|---|---|---|---|---|
| K1 | refreshToken 白名单 | `refresh:{jti}` | 7d（=refresh 有效期） | 登录/刷新时 SET | 登出 DEL；过期自动失效 | 认证源头是 Redis 白名单，#5 §1.2 口径不变；刷新时旧 jti DEL + 新 jti SET（原子轮换） |
| K2 | accessToken 拉黑 | `bl:{jti}` | 剩余有效期（≤2h） | 登出时 SET | 过期自动失效 | 双令牌体系：logout 后 access 立即不可用；filter 每次校验 |
| K3 | 排课预览 | `preview:{uuid}` | 30min | generate/preview 生成时 SET | confirm 消费后 DEL；TTL 到期自然过期（C0003） | 预览是临时产物，不落库；confirm 以 Redis 存在性为准（#5 §4.8） |
| K4 | 预览已确认标记 | `confirmed:{uuid}` | 30min（与 K3 同生命周期） | confirm 成功后 SET | TTL 到期 | 幂等拒绝 C0004 的判定键；不依赖 DB 查询历史 |
| K5 | 教师列表/详情缓存 | `cache:teacher:{id}` 与 `cache:teacher:list:{hash(query)}` | 10min | 读时未命中回源后 SET | 写后删：教师 PUT/DELETE 成功后 DEL 对应 detail + 整类 list 键（按前缀 SCAN DEL） | Cache-Aside；写后删兜住「改完读旧」；10min TTL 是最后防线 |
| K6 | 教室列表/详情缓存 | `cache:classroom:{id}` / `cache:classroom:list:{hash}` | 10min | 同 K5 | 同 K5 | 同 K5 |
| K7 | 课程列表/详情缓存 | `cache:course:{id}` / `cache:course:list:{hash}` | 10min | 同 K5 | 同 K5（课程增删改影响排课输入，需联动删 K8） | 同 K5；课程变更同时 DEL 热点课表（K8），防止课表与新课程口径不一致 |
| K8 | 热点课表查询缓存 | `cache:schedule:term:{termId}:wd:{weekDay}:slot:{startSlot}`（按查询维度组合） | 5min | 读时未命中回源后 SET | confirm/调课/取消成功后按 termId 前缀 SCAN DEL | 课表是 W6 门禁「热点课表缓存可测」的验证对象；短 TTL + 写后删双保险 |
| K9 | 排课分布式锁 | `lock:schedule:confirm:{termId}` | 30s（带看门狗续期） | confirm 入口 SETNX | 事务结束（成功/异常）finally DEL | 防同学期并发 confirm 双写；锁粒度=termId，不同学期互不阻塞（#1 :26 分布式锁用途落地） |
| K10 | 角色权限缓存 | `cache:role:{id}` 与 `cache:userperm:{userId}` | 10min | 读时回源 SET | 角色/授权变更后 DEL 受影响 userperm（授权关系表反查）；角色本体 DEL | 权限判定在 filter 里高频执行，是命中率主力；变更必须即时失效防越权残留 |
| K11 | 字典/枚举缓存 | `cache:dict:{name}`（weekDay/slot/status 等） | 1h | 启动预热 + 回源 SET | 字典表变更时 DEL | 基本不变的数据长 TTL；不涉及一致性风险 |
| K12 | 审计发送去重（幂等辅助） | `mq:dedup:{messageId}` | 24h | 消费端处理成功后 SETNX | TTL 到期 | 幂等消费的第二道防线（第一道是 DB 唯一键，见 §3.4） |
| K13 | 本地消息表补偿扫描锁 | `lock:msgcompensate` | 60s | 补偿定时任务入口 SETNX | 任务结束 DEL | 防多实例重复扫补偿表（§3.4） |
| K14 | 接口限流计数（预留） | `ratelimit:{userId}:{api}:{minute}` | 60s | 每次调用 INCR | TTL 到期 | W6 只设计不启用；AI 接口（W5）接入时使用 |

### 1.2 更新/失效策略选型

- **写后删（推荐，K5–K10 统一采用）**：先更新 DB，事务提交后 DEL 缓存。理由：写后更新需要反序列化整对象且并发写会互相覆盖；双删（写前删+写后延迟删）增加一次延迟删除调度，对 10min 级 TTL 的低危缓存收益不足——仅 K8（课表，一致性要求最高）在事务提交后补一次「延迟 500ms 二次删除」，覆盖「删除后另一事务回源旧数据」的窄窗口。
- **版本号不采用**：本项目缓存对象均为读多写少、无分页深翻场景，key 前缀 SCAN DEL 足够；引入版本号会增加 key 管理复杂度。
- **一致性边界**：缓存只承诺「最终一致，窗口 ≤ TTL 或 ≤ 一次写后删延迟」；排课 confirm 这类强一致路径不走缓存（K3/K4 是过程态不是缓存），撞场兜底永远以 DB 唯一索引为准（#5 D-2 三层分工）。

### 1.3 穿透 / 击穿 / 雪崩防护（#6 GATE-W6 要求至少实现并验证 1 项，本设计三项全给出）

| 风险 | 防护 | 实现/验证口径 |
|---|---|---|
| 穿透（查不存在的 id 反复打 DB） | 空值缓存：回源为 null 时 SET `cache:{...} = "" 占位`，TTL 60s；入参 id≤0 直接拒绝（A0001） | 验证：对不存在教师 id 连续查询，第 2 次起 DB 无新查询（日志/监控计数） |
| 击穿（热点 key 过期瞬间并发回源） | K8/K10 用互斥回源：回源前 SETNX `lock:refill:{key}` TTL 3s，未拿到锁的请求读旧值/短暂等待 | 验证：热点课表 key 过期并发 50 请求，DB 回源查询=1 |
| 雪崩（大批 key 同时过期） | TTL 加随机抖动：base ± 10%（如 10min → 9~11min 随机）；Redis 部署不与 MySQL 同机，宕机降级为「直连 DB + 限流」而非拒绝服务 | 验证：批量预热后观察 key 过期时间分布非同一秒 |

### 1.4 不缓存清单

以下**禁止**进缓存，理由逐一注明：

1. **排课生成/确认的算法输入输出**（除 K3 预览外的中间态）——算法层内存判定是正确性来源，缓存副本会造成「以旧数据排课」。
2. **schedule 表行本体与冲突检测结果**——撞场判定必须实时读 DB（FOR UPDATE / 唯一索引），缓存会绕过三层兜底（#5 §6）。
3. **audit_log**——只追加、按时间查询，缓存无收益且有合规风险；异步化走 MQ 不走 Redis。
4. **JWT 明文与密码哈希**——安全红线；jti 黑/白名单按 K1/K2 设计且值不含敏感载荷。
5. **constraint_rule 启用集**——试排（API-32）要求「用库内规则实时读」，缓存会造成预览与 confirm 口径分叉。
6. **分页结果整体**——只缓存按 key 模式可枚举的单页 hash（K5/K8 的 list 键带 query hash），禁止缓存「全表」。

---

## 2. RabbitMQ 拓扑

### 2.1 拓扑图（Mermaid，含 DLQ 与重试）

```mermaid
flowchart LR
    subgraph 生产者
        SC[ScheduleService.confirm]
        AS[审计切面]
        AI[AI 模块 W5]
    end
    EX_MAIN[schedule.exchange<br/>topic · durable]
    EX_DLY[retry.exchange<br/>topic · durable]
    EX_DLX[dlx.exchange<br/>topic · durable]
    Q_CONFIRM[queue: schedule.confirm<br/>durable · dlx=dlx.exchange]
    Q_AUDIT[queue: audit.log<br/>durable · dlx=dlx.exchange]
    Q_NOTIFY[queue: notification<br/>durable · dlx=dlx.exchange]
    Q_DLY[queue: retry.wait.30s<br/>TTL=30000 · 死信回 schedule.exchange]
    Q_DLQ[queue: dead.letter<br/>durable]
    C_AUDIT[AuditConsumer<br/>异步落 audit_log]
    C_NOTIFY[NotificationConsumer<br/>W6 只记录日志占位]
    C_IDEMP[幂等校验<br/>DB 唯一键 + K12]

    SC -- confirm.completed --> EX_MAIN
    AS -- audit.event --> EX_MAIN
    AI -- ai.badcase --> EX_MAIN
    EX_MAIN -- rk: schedule.confirm --> Q_CONFIRM
    EX_MAIN -- rk: audit.log --> Q_AUDIT
    EX_MAIN -- rk: notification --> Q_NOTIFY
    Q_CONFIRM -- 失败 nack/requeue=false --> EX_DLY
    Q_AUDIT -- 失败 --> EX_DLY
    Q_NOTIFY -- 失败 --> EX_DLY
    EX_DLY -- rk: 原路由+".retry" --> Q_DLY
    Q_DLY -- TTL 到期死信 --> EX_MAIN
    Q_CONFIRM -- 重试≥3次仍败 --> EX_DLX
    Q_AUDIT -- 重试≥3次仍败 --> EX_DLX
    Q_NOTIFY -- 重试≥3次仍败 --> EX_DLX
    EX_DLX -- rk: 原路由 --> Q_DLQ
    Q_CONFIRM --> C_IDEMP --> C_AUDIT
    Q_AUDIT --> C_IDEMP --> C_AUDIT
    Q_NOTIFY --> C_NOTIFY
    Q_DLQ --> 人工排查/补偿任务
```

### 2.2 exchange / queue / routing key 清单

| 对象 | 名称 | 类型 | 关键参数 |
|---|---|---|---|
| 主交换机 | `schedule.exchange` | topic | durable；无 alternate |
| 重试交换机 | `retry.exchange` | topic | durable；绑定到 TTL 队列 |
| 死信交换机 | `dlx.exchange` | topic | durable |
| 确认队列 | `schedule.confirm` | classic | durable；`x-dead-letter-exchange=dlx.exchange`；重试路径经 retry 队列 |
| 审计队列 | `audit.log` | classic | durable；同上 DLX |
| 通知队列 | `notification` | classic | durable；同上 DLX |
| 延迟重试队列 | `retry.wait.30s` | classic | durable；`x-message-ttl=30000`；死信回 `schedule.exchange`（带 `.retry` 后缀还原原路由） |
| 死信队列 | `dead.letter` | classic | durable；无消费者，靠监控告警 + 补偿任务 |
| routing key | `schedule.confirm` / `audit.log` / `notification` / `ai.badcase` | — | 重试消息 rk 追加 `.retry`（`schedule.confirm.retry`），TTL 到期还原 |

### 2.3 消息体 schema（字段级）

统一信封（所有消息共用外层，`payload` 按类型内嵌）：

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| messageId | string(UUID) | 是 | 全局唯一，幂等键载体 |
| type | string | 是 | `SCHEDULE_CONFIRMED` / `AUDIT_EVENT` / `SCHEDULE_CHANGED` / `AI_BADCASE` |
| occurredAt | string(ISO-8601) | 是 | 业务发生时间（非发送时间） |
| termId | long | 否 | 排课类消息必填 |
| operatorId | long | 是 | 触发操作的 userId |
| payload | object | 是 | 见各类型 |
| traceId | string | 是 | 与 HTTP 侧 traceId 贯穿，排障对齐（#5 §1.1） |

各类型 payload：

- **SCHEDULE_CONFIRMED**（rk `schedule.confirm`）：`{ previewId: UUID, scheduleIds: long[], placedCount: int, unplacedCount: int, softScoreTotal: decimal }`
- **AUDIT_EVENT**（rk `audit.log`）：`{ operation: string(={模块}_{动作}), targetId: long, detailJson: string, success: boolean }`——审计切面把「已同步写库的审计」改为「同步写库 + MQ 异步副本通知」（见 §3.2，审计主写仍在事务内，MQ 是异步化补充通道）
- **SCHEDULE_CHANGED**（rk `notification`）：`{ scheduleId: long, action: PUT|DELETE|CANCEL, weekDay: int, startSlot: int }`
- **AI_BADCASE**（rk `ai.badcase`）：`{ question: string, answer: string, score: int, evalSetRef: string }`——#5 D-4 中「Bad Case 入队」的落点，W6 建管道、W5 产消息

### 2.4 可靠性配置

- **publisher confirm**：`publisher-confirm-type=correlated`，`publisher-returns=true`；confirm 回调失败或 returned 时写本地消息表（§3.4）待补偿。
- **consumer ack**：手动 ack；业务成功 `basicAck`；可重试异常 `basicNack(requeue=false)` 进重试链路；不可重试异常（schema 不符）直接进 DLX。
- **重试**：`retry.wait.30s` 延迟队列，消息头 `x-retry-count` 计数；≥3 次（满足 GATE-W6「重试 ≥3 次」）仍失败 → DLX → `dead.letter`。重试间隔固定 30s（引入延迟分级队列属过度设计，DLQ 人工介入即可覆盖剩余场景）。
- **幂等消费**：第一道=DB 业务唯一键（audit_log 用 `(trace_id, operation)`、通知用 `(message_id)` 唯一索引，重复插入捕获 DuplicateKeyException 视为成功）；第二道=Redis `mq:dedup:{messageId}` SETNX（K12），挡住 DB 写之前的重复消费。
- **顺序性**：排课类消息以 `scheduleId` 为序键，同一 scheduleId 的消息单队列天然有序（单消费者）；不引入多消费者分片——W6 规模下吞吐足够，跨队列乱序问题不存在。

### 2.5 三条消息流（≥3 条验收要求）

1. **confirm → 通知流**：`ScheduleService.confirm` 事务提交 → 发 `SCHEDULE_CONFIRMED`（rk `schedule.confirm`）→ 幂等校验 → NotificationConsumer 记录占位日志（W6）并 DEL 课表缓存（K8 按 termId 前缀）。
2. **审计异步副本流**：审计切面写 audit_log（事务内，主链路不丢）→ 发 `AUDIT_EVENT` → AuditConsumer 做异步副本处理（供 W7 起的归档/分析消费）。
3. **调课/取消 → 变更通知流**：`PUT/DELETE /api/schedules/{id}` 提交 → 发 `SCHEDULE_CHANGED` → 消费端 DEL 对应缓存键 + 占位通知。
4. **（附）AI Bad Case 流**：W5 AI 问答低分回答入队 `AI_BADCASE` → 落评测记录（W6 只建管道与消费者壳）。

---

## 3. 关键集成流程

### 3.1 排课确认主流程（与 #5 confirm 事务对齐）

```mermaid
sequenceDiagram
    participant C as Client(ADMIN)
    participant S as ScheduleService
    participant DB as MySQL
    participant R as Redis
    participant MQ as RabbitMQ

    C->>S: POST /api/schedules/confirm {previewId}
    S->>R: SETNX lock:schedule:confirm:{termId}(K9)
    alt 未拿到锁
        S-->>C: 409 C0001（并发确认冲突）
    end
    S->>R: EXISTS preview:{uuid}(K3) / GET confirmed:{uuid}(K4)
    alt 无预览
        S-->>C: 404 C0003
    else 已确认
        S-->>C: 409 C0004
    end
    S->>DB: BEGIN; 批量 INSERT draft
    alt 撞唯一索引
        S->>DB: ROLLBACK
        S-->>C: 409 C0001 重报冲突
    end
    S->>DB: 写 audit_log（事务内主写）
    S->>DB: COMMIT
    S->>R: SET confirmed:{uuid}; DEL preview:{uuid}; 释放 K9
    S->>MQ: 发 SCHEDULE_CONFIRMED（confirm 成功后发，事务外）
    MQ-->>S: publisher confirm
    alt confirm 失败/returned
        S->>DB: 写本地消息表（status=PENDING）
    end
    Note over MQ: 消费端：幂等 → DEL K8 课表缓存 → 占位通知
```

要点：**先提交事务、后发消息**，消息失败不影响 confirm 结果（HTTP 已返回成功），由补偿兜底——这正是 GATE-W6「审计异步化后不丢消息（MQ 发送失败有补偿路径）」的实现方式。

### 3.2 手动调课 / 取消

与 confirm 同构：DB 事务（含乐观锁 version 校验，#5 D-3）→ 提交后发 `SCHEDULE_CHANGED` → 消费端失效缓存。区别：调课高频且单条，不发 confirm 类大消息；冲突拒绝（409 C0002/C0001）不发消息，仅审计切面留痕（#5 §1.4 被拒操作也留痕）。

### 3.3 失败补偿选型：本地消息表（理由）

**选本地消息表，不选 RabbitMQ 事务消息（transactional message / 延迟二阶段确认）。**

| 维度 | 本地消息表 | 事务消息 |
|---|---|---|
| 与现有事务模型契合 | confirm 本就是单事务（#5 API-33），事务内顺手插一行，零新增协调 | 需要半消息+回查机制，与「单事务批量 INSERT」模型叠加两层提交语义 |
| 一致性保证 | 消息与业务同事务，绝不出现「业务成功但消息凭空丢」 | 半消息期间 consumer 不可见，回查依赖业务反查接口实现正确 |
| 实现复杂度 | 一张表 + 一个定时补偿任务 | 事务回查接口、状态机、幂等回查都要自建 |
| 运维可观测 | PENDING 行数直接 SQL 可查，可进 §4 监控 | 状态散在 broker，排障需两套工具 |

选型理由成立的前提（本设计满足）：业务表与消息表同库（单数据源，无跨库事务）；补偿任务幂等（靠消费端幂等键兜底重复投递）。

本地消息表 `local_message`（设计，W6 落地）：

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT PK | 自增 |
| message_id | VARCHAR(36) UK | UUID，幂等键 |
| type | VARCHAR(32) | 消息类型（同 §2.3） |
| routing_key | VARCHAR(64) | 发送路由 |
| payload | TEXT | JSON 信封 |
| status | TINYINT | 0=PENDING / 1=SENT / 2=DEAD |
| retry_count | INT | 已重试次数 |
| next_retry_at | DATETIME | 指数退避：30s→60s→120s |
| created_at / sent_at | DATETIME | 排障用 |

补偿任务：每 30s 扫 `status=0 AND next_retry_at<=NOW()`，重发并回写状态；连续 5 次失败置 DEAD 并告警。入口加 K13 锁防多实例重复扫。

### 3.4 可靠性四场景方案（重复/丢失/堆积/顺序）

| 场景 | 风险 | 方案 |
|---|---|---|
| 重复 | consumer 处理成功但 ack 前宕机，重投后二次处理 | 双层幂等：DB 唯一键（最终裁决）+ Redis SETNX（K12，前置挡板）；消费逻辑写成「重复=成功」 |
| 丢失 | broker 落盘前宕机 / publisher 发送失败 / 消费失败 | 三段闭合：queue+message durable；publisher confirm 失败写本地消息表；消费 nack 进重试链路，≥3 次进 DLQ；审计主写仍在事务内，MQ 副本丢失不影响合规留痕 |
| 堆积 | 消费端慢/宕机，队列积压 | 监控队列深度（§4）告警；consumer 并发数可配（W6 规模单实例 2~4 并发足够）；极端堆积时 DLQ 消息可由补偿任务按 messageId 批量重放 |
| 顺序 | 同一 schedule 的调课消息乱序 | 单队列单消费者天然有序 + 以 scheduleId 为序键；消费逻辑自校验 occurredAt 乱序时丢弃旧消息并告警；不做跨队列路由拆分 |

---

## 4. 可观测：监控指标与告警阈值

| # | 指标 | 采集来源 | 正常值 | 告警阈值 |
|---|---|---|---|---|
| M1 | 队列深度（各 queue 消息数） | RabbitMQ management API | <100 | >1000 持续 5min |
| M2 | 消费延迟（消息入队→ack 时长 P95） | 消费端埋点 | <2s | >10s |
| M3 | 消费失败率（nack/总消费） | 消费端埋点 | <1% | >5% 持续 5min |
| M4 | DLQ 消息数 | `dead.letter` 队列深度 | 0 | >0 即告警 |
| M5 | 本地消息表 PENDING/DEAD 行数 | SQL 定时统计 | PENDING<10 且持续下降 | PENDING>50 或 DEAD>0 |
| M6 | Redis 命中率 | INFO stats（keyspace_hits/misses） | >80%（K5–K11 生效后） | <60% 持续 10min |
| M7 | Redis 内存使用 / 淘汰键数 | INFO memory（used_memory, evicted_keys） | <70% maxmemory；evicted=0 | >85% 或 evicted>0/分钟 |
| M8 | publisher confirm 失败数 | confirm 回调埋点 | 0 | >0 |

容量估算（假设与算式）：

- **消息量**：W4–W8 单学期排课操作峰值按「confirm 100 次/天 × 2 条消息 + 调课 500 次/天 × 1 条 + 审计副本 2000 条/天」≈ 3200 条/天、峰值 1 条/s——单节点 RabbitMQ（万级/s 吞吐）余量 >3 个数量级，无需集群。
- **缓存大小**：教师 50×2KB + 教室 30×2KB + 课程 200×3KB + 热点课表（9 表基数 × term 1 × 组合键 ≤500）×5KB ≈ **3.3MB** 上限，加 50% 冗余与 Redis 自身开销，maxmemory=128MB 足够（预留 K14 限流与 W5 RAG 缓存扩展）。
- **算式依据**：规模取 #6 §5 性能验收同一数据集（50 教师/30 教室/200 课程），不另设假设。

---

## 5. 安全与运维

| # | 项 | 设计 |
|---|---|---|
| 1 | Redis 认证 | requirepass + Spring 配置注入（不入代码库，走环境变量）；W7 部署 compose 内网暴露，不映射公网端口 |
| 2 | RabbitMQ 认证 | 独立 vhost `scheduler`；应用账号仅授予该 vhost 的 configure/write/read；管理账号分离；密码环境变量注入 |
| 3 | Key/权限边界 | 缓存键统一 `cache:`/`preview:`/`refresh:`/`bl:`/`lock:`/`mq:` 前缀，运维按前缀批量清理，禁止 FLUSHALL 日常使用 |
| 4 | 消息脱敏 | payload 不含密码/令牌/身份证级字段；audit 副本 detailJson 发送前过滤敏感字段（与 #5 §1.4 detail_json 白名单一致）；operatorId 只传 id 不传姓名 |
| 5 | 敏感日志 | 消费失败日志打印 messageId+type，不打印 payload 全文（含学生/教师姓名的场景字段做截断） |
| 6 | 容量运维 | §4 算式；Redis maxmemory=128MB + LRU 淘汰策略兜底；RabbitMQ 磁盘告警（durable 消息堆积时）对接 M1 |

---

## 6. 测试与验收对接（对应 #6 GATE-W6 三件套，给步骤不写代码）

| GATE-W6 条目 | 本设计落点 | 验收步骤 |
|---|---|---|
| 热点课表缓存可测（命中率或一致性验证 1 个真实场景） | K8 + M6 | 步骤：①预热后查同一课表查询 10 次，读 Redis INFO 比对 hits 增量；②一致性场景：confirm 新课表后立即查，断言读到新数据（写后删生效），记录命令与输出 |
| 穿透/击穿/雪崩至少实现并验证 1 项 | §1.3 三项全设计 | 推荐验证穿透项：对不存在教师 id 连续查 5 次，断言第 2 次起 DB 无新查询（慢日志/计数），输出贴验收记录 |
| RabbitMQ 三件套：重试≥3 + DLQ + 幂等（任缺 FAIL） | §2.4 重试链路、`dead.letter`、双层幂等 | 步骤：①注入消费失败（临时抛异常），观察 30s 延迟重试 3 次后消息进 dead.letter；②同一 messageId 重复投递 2 次，断言业务表只 1 行；③每步贴管理界面截图或 API 输出 |
| 审计异步化不丢消息（发送失败有补偿路径） | §3.1 本地消息表 + M5 | 步骤：①停 broker 后触发 confirm，断言 HTTP 仍成功、local_message 出现 PENDING 行；②恢复 broker，等补偿任务重发，断言 PENDING→SENT 且 audit 副本到达；输出贴记录 |

以上步骤均由验收方按 #6 §8 记录模板执行；本卡不写测试代码。

---

## 7. 与 W5 / W7 边界（不重复设计清单）

| 事项 | 归属 | 本卡动作 |
|---|---|---|
| RAG 问答结果缓存（问题归一化/键/TTL） | W5（#9 承宇） | 本卡只在 §1.4 第 6 条与 K14 注明预留，不定义其键结构 |
| AI 接口限流 | W5 | K14 只给键模式与 TTL，阈值策略 W5 定 |
| ai.badcase 消息的产生方与消费逻辑 | W5 | 本卡只建管道（rk/queue/schema），消费者为占位壳 |
| docker compose 中 Redis/RabbitMQ 的部署参数（镜像、端口、volume） | W7 | 本卡 §5 只给认证/vhost 要求，不写 compose |
| CI 中 Redis/MQ 的集成测试环境 | W7 | 本卡 §6 只给验收步骤 |
| 死信/堆积的长期归档与分析 | W7 运维期 | M4/M5 告警口径本卡定义，归档策略 W7 定 |

---

## 8. 自检

| 检查项 | 要求 | 实测 | 方法（可复跑） |
|---|---|---|---|
| Redis 键设计表 | ≥10 键 | 14（K1–K14，每键含 key 模式/TTL/更新时机/失效策略/一致性说明） | `Select-String '^\| K\d+ \|' docs/10_redis_mq_design/W6_Redis与RabbitMQ集成方案设计.md` 计数 |
| Mermaid 拓扑图 | ≥1 张含 DLQ/重试 | 2（§2.1 flowchart + §3.1 sequence） | `Select-String '```mermaid'` 计数 |
| 消息流 | ≥3 条 | 4（§2.5 消息流 1–4） | 清点 §2.5 编号条目 |
| 可靠性场景 | ≥4 | 4（重复/丢失/堆积/顺序，§3.4） | 清点 §3.4 表行 |
| 监控指标 | ≥6 | 8（M1–M8） | `Select-String '^\| M\d \|'` 计数 |
| 边界 | 不写代码、不改 #1/#5/#6 | 满足：本次变更仅新增本文件 | `git status --short` 核对改动范围 |
| 上游版本核对 | 交付前核版本 | #5 v2.1（revision 8 已验收）、#6 v1 已验收、#1 已定稿，均以当前验收版为准 | team tasks 读取 + 文件版本表 |

**声明**：本文档为设计文档，未写业务代码与测试代码；未修改 docs/01_arch_review/、docs/05_detail_design/、docs/06_acceptance/ 下任何文件。与 #5 confirm 事务（API-33 单事务批量 + C0003/C0004）与 #6 GATE-W6 四条门禁逐条对齐，见 §3.1 与 §6。
