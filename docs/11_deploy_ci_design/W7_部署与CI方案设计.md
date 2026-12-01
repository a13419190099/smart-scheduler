# W7：部署与 CI 方案设计

| 版本 | 日期 | 作者 | 变更 |
|---|---|---|---|
| v1 | 2026-12-01 | 玄策 | 首版：覆盖 resultDefinition 全部 9 项产出与 9 项验收标准 |

**上游依赖与版本**（交付前已核对现行验收版）：#1 定稿模板（已定稿）；#5《W4 实施详细设计》v2.1（revision 8，白砚验收）；#6《验收标准与测试方案》v1（GATE-W7 见其 §6，衡数验收）；#9《W5 RAG 技术方案设计》（进行中，其 §8 声明留给 W7 的边界按当前版本引用，若验收后有变更走本文 §10 差异清单）；#10《W6 Redis 与 RabbitMQ 集成方案设计》v1（衡数验收）。交叉引用只引不复制。

**边界声明**：本卡只出设计文档，不写 Dockerfile/compose/CI 脚本/业务代码，不改 #1/#5/#6/#9/#10。路线图 W7 要求：Dockerfile + compose（MySQL/Redis/应用）→ 云服务器部署或内网穿透；GitHub Actions push 自动构建+测试。

---

## 1. 环境拓扑

### 1.1 拓扑图（dev/test/prod 三环境）

```mermaid
flowchart TB
    subgraph DEV["dev（开发机 Windows + Docker Desktop）"]
        DEVAPP[应用 :8080<br/>mvn spring-boot:run 直跑或容器]
        DEVDB[(MySQL 8.4 :3306<br/>volume dev-mysql)]
        DEVREDIS[Redis 7 :6379]
        DEVMQ[RabbitMQ 3.13 :5672/:15672]
        DEVES[Elasticsearch 8 :9200]
        DEVLLM[LLM API<br/>外部 HTTPS]
        DEVAPP --> DEVDB & DEVREDIS & DEVMQ & DEVES & DEVLLM
    end
    subgraph TEST["test（同一台机 compose 项目名 test）"]
        CIAPP[应用容器 :8081<br/>CI 自动部署]
        CIDB[(MySQL :3307<br/>volume test-mysql)]
        CIREDIS[Redis :6380]
        CIMQ[RabbitMQ :5673/:15673]
        CIES[ES :9201]
        CIAPP --> CIDB & CIREDIS & CIMQ & CIES & DEVLLM
    end
    subgraph PROD["prod（云服务器 2C4G，单机）"]
        PRODAPP[应用容器 :8080<br/>Nginx 反代 + HTTPS]
        PRODDB[(MySQL :3306<br/>volume prod-mysql)]
        PRODREDIS[Redis :6379<br/>requirepass]
        PRODMQ[RabbitMQ :5672<br/>vhost scheduler]
        PRODES[ES 单节点 :9200<br/>内存锁定]
        PRODLLM[LLM API<br/>外部 HTTPS]
        USER[教务员/教师浏览器] --> NGINX[Nginx :443] --> PRODAPP
        PRODAPP --> PRODDB & PRODREDIS & PRODMQ & PRODES & PRODLLM
    end
```

### 1.2 服务清单：端口 / 卷 / 资源估算（按 #6 性能验收同规模：50 教师/30 教室/200 课程）

| 服务 | 版本 | 端口（宿主） | 卷 | 内存上限 | 依据 |
|---|---|---|---|---|---|
| 应用（Spring Boot 3.x，JDK 17） | — | 8080（test 8081） | 无状态 | 768MB（-Xmx512m） | 9 表 + 49 接口规模，堆外留 Meta/线程 |
| MySQL | 8.4.9（对齐 Human 本机已装版本） | 3306（test 3307） | `vol-mysql`（data） | 1GB | 9 表数据量小，innodb_buffer_pool=256MB |
| Redis | 7.x | 6379（test 6380） | `vol-redis`（data） | 256MB（maxmemory 128MB） | #10 §4 算式：缓存 ≈3.3MB，128MB 富余 |
| RabbitMQ | 3.13-management | 5672/15672（test +1） | `vol-rabbitmq`（data） | 512MB | #10 §4：3200 条/天，单节点富余 3 个数量级 |
| Elasticsearch | 8.x 单节点 | 9200（test 9201） | `vol-es`（data） | 1GB（堆 512m） | #9 选型 A：知识库 <1000 片，单节点够用 |
| Nginx（仅 prod） | 1.25 | 80/443 | `vol-nginx`（证书/日志） | 64MB | 公网接入 + HTTPS（#9 留给 W7 边界） |
| LLM API | 外部 | 出站 443 | 无 | — | #9 §2 选型，仅出站调用 |

合计 prod 稳态 ≈ 3.6GB / 4GB 上限——单机 2C4G 可承载；ES 与 RabbitMQ 内存上限写死，防止单服务挤爆整机（对应 #10 M7 的 Redis 与此处各服务联动观察）。

### 1.3 三环境差异表

| 维度 | dev | test | prod |
|---|---|---|---|
| 承载 | Human 开发机 | 同机 compose（项目名 `scheduler-test`） | 云服务器（或内网穿透过渡） |
| 应用形态 | IDE 直跑 | CI 部署镜像（git sha 标签） | CI 部署镜像（semver 标签） |
| 数据 | 手工造数 | CI 每次重建 schema（Flyway migrate clean→migrate 仅限 test） | Flyway 只前进，禁止 clean |
| 密钥来源 | 本地 `.env`（gitignore） | 仓库 Secrets 注入 | 服务器环境文件（root:600） |
| HTTPS | 无 | 无 | Nginx + Let's Encrypt |
| Knife4j 文档 | 开 | 开 | 关（profile 关闭） |
| 日志级别 | DEBUG | INFO | INFO，SQL 不打参数值 |

---

## 2. 镜像与构建（只给规格，不写 Dockerfile）

| 项 | 规格 | 理由 |
|---|---|---|
| 基础镜像 | 构建段 `maven:3.9.9-eclipse-temurin-17`；运行段 `eclipse-temurin:17-jre`（不是 JDK） | Human 本机 JDK 17.0.21/Maven 3.9.9 对齐；JRE 减体积 |
| 构建方式 | 多阶段：阶段 1 `mvn -q -DskipTests package`，阶段 2 仅 COPY target/*.jar | 运行镜像不含 Maven 与源码 |
| 分层缓存 | 依赖层先 `mvn dependency:go-offline` 单独一层，再拷 `pom.xml` 变更后仅重拉依赖；Spring Boot 分层 jar（layertools extract） | 代码改动不重下依赖，CI 提速主手段 |
| 镜像标签 | CI 构建：`{git sha 前 7 位}` + `{semver}`（tag 触发时）；latest 禁止用于 prod 部署 | 回滚按 tag 精确回退 |
| 镜像仓库 | GitHub Packages（ghcr.io），仓库内闭环免新增第三方凭据 | 与 GitHub Actions 同源，Secret 复用 GITHUB_TOKEN |
| 体积目标 | 运行镜像 <300MB | 排除镜像膨胀风险（§9 R5） |

---

## 3. CI 流水线（GitHub Actions，10 阶段）

**选型理由（GitHub Actions vs GitLab CI）**：GATE-W7 明确要求「GitHub Actions push 自动构建+测试全绿」，仓库托管在 GitHub（W4 已 git init 并要求 push 流程），Actions 与 ghcr.io/GITHUB_TOKEN 原生集成、私有仓库每月 2000 分钟免费额度对本项目（单次流水线 ≈8 分钟）充足；GitLab CI 需另建实例或用 gitlab.com 且要求镜像仓库二选一迁移——**选 GitHub Actions，无歧义空间**。

| 阶段 | 名称 | 触发 | 内容与质量门禁 | 失败处理 |
|---|---|---|---|---|
| S1 | checkout | push/PR/tag | 拉源码 + fetch-depth:0（版本号取 tag） | 终止 |
| S2 | build | 同上 | `mvn -q compile`，Maven 缓存 `~/.m2`（key=pom.xml hash） | 终止，贴编译错误 |
| S3 | unit | 同上 | `mvn test`， surefire 报告上传 artifact；**门禁：全绿** | 终止，PR 打 ❌ |
| S4 | static-check | 同上 | Checkstyle + SpotBugs（阈值 0 高危）；与 #8 CR-C6 静态检查口径一致 | 终止 |
| S5 | integration | push to main / PR 合并前 | Testcontainers 起 MySQL/Redis/RabbitMQ 跑 @SpringBootTest 集成测试；#6 CP-1~6 冲突并发用例在此层执行（用例归 #6，本卡只定义跑的位置） | 终止；Testcontainers 失败重试 1 次（网络抖动） |
| S6 | image-build+scan | push to main / tag | 构建镜像 → Trivy 扫描（CRITICAL 漏洞阻断）→ 推 ghcr.io（sha 标签） | 终止，不推仓库 |
| S7 | deploy-staging | push to main | SSH 到部署机，compose 项目 `scheduler-test` 用 sha 镜像滚动更新 | 终止，保留旧容器 |
| S8 | smoke-staging | S7 后自动 | 冒烟脚本断言：health 200 → 登录拿 token → generate → confirm → 课表查询（即 GATE-W7 冒烟链路自动化版） | 终止，通知并保留现场 |
| S9 | approve-prod | tag `v*` 触发 | **人工审批**（GitHub Environment protection rule，批准人=Human） | 拒绝则停在 staging |
| S10 | deploy-prod+verify | S9 批准后 | semver 镜像蓝绿切换（§7）→ prod 冒烟同 S8 → 失败自动回滚上一 tag | 自动回滚 + 告警 |

缓存策略：`~/.m2`（S2/S3/S5 共享）、Docker layer（buildx cache-from ghcr）。产物：测试报告、Trivy 报告、镜像（ghcr）。并发控制：`concurrency` 按 ref 取消旧跑，防 main 连续 push 堆积。

---

## 4. 配置与密钥

### 4.1 环境变量表（17 项）

| # | 名称 | 用途 | 默认（dev） | 是否密钥 | 所属环境 |
|---|---|---|---|---|---|
| E1 | SPRING_PROFILES_ACTIVE | 环境 profile | dev | 否 | 三环境 |
| E2 | SERVER_PORT | 应用端口 | 8080 | 否 | 三环境 |
| E3 | SPRING_DATASOURCE_URL | MySQL JDBC | jdbc:mysql://localhost:3306/scheduler | 否 | 三环境 |
| E4 | SPRING_DATASOURCE_USERNAME | DB 用户 | scheduler | 否 | 三环境 |
| E5 | SPRING_DATASOURCE_PASSWORD | DB 密码 | 本地弱口令 | **是** | 三环境 |
| E6 | SPRING_DATA_REDIS_HOST | Redis 地址 | localhost | 否 | 三环境 |
| E7 | SPRING_DATA_REDIS_PORT | Redis 端口 | 6379 | 否 | 三环境 |
| E8 | SPRING_DATA_REDIS_PASSWORD | Redis requirepass | 空 | **是** | test/prod |
| E9 | SPRING_RABBITMQ_HOST | MQ 地址 | localhost | 否 | 三环境 |
| E10 | SPRING_RABBITMQ_USERNAME | MQ 用户 | guest（dev）/scheduler（test/prod） | 否 | 三环境 |
| E11 | SPRING_RABBITMQ_PASSWORD | MQ 密码 | guest | **是** | 三环境 |
| E12 | SPRING_RABBITMQ_VIRTUAL_HOST | vhost | /（#10 §5：test/prod 用 `scheduler`） | 否 | test/prod |
| E13 | JWT_SECRET | 签名密钥（HS256，≥32 字节随机） | 本地固定开发值 | **是** | 三环境 |
| E14 | LLM_API_KEY | 模型 API Key（#9 留给 W7 管理） | 空（未配置走降级） | **是** | 三环境 |
| E15 | LLM_BASE_URL | 模型网关地址 | #9 §2 推荐值 | 否 | 三环境 |
| E16 | ES_HOST | Elasticsearch 地址 | localhost:9200 | 否 | 三环境 |
| E17 | JAVA_OPTS / TZ | JVM 参数与时区 Asia/Shanghai | -Xmx512m | 否 | 三环境 |

### 4.2 配置优先级与密钥管理

- 优先级：环境变量 > application-{profile}.yml > application.yml > 代码默认值（Spring 标准序）。代码与配置文件**零密钥**；dev 弱口令仅限本地。
- 密钥管理：CI 阶段（S3/S5/S7/S8）用仓库 Secrets 注入（DB/Redis/MQ/JWT/LLM 五项，E5/E8/E11/E13/E14）；prod 密钥存部署机 `/etc/scheduler/env`（root:600），S10 只引用不传输；密钥轮换换 Secrets 重跑即可，镜像不携带任何密钥。
- 泄露防线：`.env*`、`*.pem` 进 .gitignore（Task #4 已建）；Trivy 扫描含 secret 检测（S6）；历史泄露 = 立即轮换 + `git filter-repo` 清史（§9 R1）。

---

## 5. 健康检查与启停

| 项 | 设计 |
|---|---|
| liveness | `/actuator/health/liveness`：仅进程存活，不查依赖——防依赖抖动引发重启风暴 |
| readiness | `/actuator/health/readiness`：聚合 DB（JDBC）、Redis（ping）、RabbitMQ（连接）、ES（cluster health）四个 HealthIndicator；任一 DOWN → NOT_READY，Nginx/compose 摘流 |
| 业务健康 | `GET /api/ai/health`（API-48）属业务层：依赖异常返回 DEGRADED 仍 200，调用失败 503 D0001（#5 :358）——与 readiness 分工：readiness 决定接不接流量，ai/health 给人看状态 |
| 启动顺序 | compose `depends_on: condition: service_healthy`：MySQL → Redis → RabbitMQ → ES → 应用；各中间件镜像自带健康检查命令 |
| 优雅停机 | `server.shutdown=graceful`（等待 30s）+ RabbitMQ 消费者停接新消息、drain 在途后 ack；SIGTERM 由 compose stop_grace_period=40s 承接——在途 confirm 不被硬杀（对齐 #5 API-33 单事务完整性） |

---

## 6. 可观测

- **日志**：logstash JSON encoder，字段含 `traceId`（与 #5 §1.1 HTTP 侧贯穿，MQ 侧用 #10 消息信封 traceId 对齐）、`level`、`logger`、`message`；单行 JSON 便于 grep；SQL 参数值与密钥不落日志。
- **指标**（Micrometer → Prometheus `/actuator/prometheus`，8 项）：

| # | 指标 | 告警阈值（prod，Prometheus rules） |
|---|---|---|
| O1 | http_server_requests P95（按 uri） | >1.5s 持续 5min |
| O2 | 排课生成耗时（自定义 Timer，generate/confirm） | P95>5s（对齐 #6 §5 排课阈值） |
| O3 | JVM 内存使用率 | >85% 持续 5min |
| O4 | RabbitMQ 队列深度/DLQ 数 | 复用 #10 M1/M4 口径（>1000 / >0） |
| O5 | Redis 命中率/内存 | 复用 #10 M6/M7 口径（<60% / >85%） |
| O6 | Flyway 迁移执行失败计数 | >0 即告警 |
| O7 | LLM 调用错误率与耗时（E14 配置后） | 错误率>10% 持续 5min |
| O8 | readiness 非 READY 时长 | >2min |

- **日志保留**：应用日志 Docker json-file（max-size 50m × 5）；Nginx 日志 14 天轮转；Prometheus 本地 15 天（单机规模不搭 Thanos）。

---

## 7. 发布与回滚

**发布方式选型：单机蓝绿（compose 项目双套 + Nginx upstream 切换），不选滚动更新。** 理由：单机无编排平台，滚动更新=原地重建容器，期间服务中断且失败回退慢；蓝绿两套容器组并存，切换=改一次 Nginx upstream + reload（秒级），回滚=指回旧组，且旧组保留 24h 观察窗。Kubernetes 不引入——2C4G 单机跑不动控制面，属过度设计。

**DB 迁移（Flyway）与向后兼容规则**：迁移随应用启动自动执行；版本文件 `V{n}__{desc}.sql` 只增不改；**兼容规则**：每个迁移必须与上一版镜像共存可跑（先加列后删列、新列可空/带默认、禁 DROP 有数据列——删列放下一个版本）；prod 禁 `flyway clean`，test 允许重建。

**回滚步骤**：
1. Nginx upstream 指回旧蓝组 → reload（应用层回滚，≤1 分钟）。
2. 若回滚涉及上一版 schema：**只回滚镜像，不回滚迁移**（按兼容规则旧代码本就能跑新 schema）；破坏性迁移（真删列）发布前必须先发「双写/停写窗口」公告并人工确认——此为迁移不可逆边界。
3. 回滚后跑 S8 同款冒烟脚本，结果贴发布记录。

**发布清单（可勾选）**：
- [ ] CI S1–S6 全绿（含 Trivy 无 CRITICAL）
- [ ] staging 冒烟通过（S8 输出留存）
- [ ] 迁移脚本过兼容规则自查（无 DROP/改列语义）
- [ ] 人工审批完成（S9）
- [ ] prod 冒烟通过 + 旧蓝组保留
- [ ] 发布记录写入：tag、sha、迁移版本、冒烟输出、执行人

---

## 8. GATE-W7 门禁对齐（#6 §6，逐条验收步骤与证据）

| 门禁（智能排课系统_验收标准与测试方案.md:286） | 本设计落点 | 验收步骤与证据 |
|---|---|---|
| docker compose 一键起 MySQL/Redis/应用 | §1.2 服务清单 + §5 启动顺序（含 ES/MQ，超出门禁最低要求） | 步骤：空机 `docker compose up -d` 后 `docker compose ps` 全 healthy；证据：ps 输出截图 |
| GitHub Actions push 自动构建+测试全绿 | §3 S1–S6 + 徽章 | 步骤：push 一次小改动，看 Actions 运行 S1–S6 全绿；证据：run 链接与结论页 |
| 部署环境跑核心冒烟（登录→generate→confirm→课表查询） | §3 S8/S10 冒烟脚本 | 步骤：staging 与 prod 各跑一次，四步断言全过；证据：脚本输出（含各步 HTTP 状态码与错误码位） |
| GET /api/ai/health 在部署环境正常 | §5 业务健康 + #9 §3.2 契约 | 步骤：部署环境带 token 调用，断言 200 且 status 字段如实（依赖缺失时 DEGRADED 而非假绿）；证据：响应 JSON |
| （可选加分）JMeter 压测 QPS 写入 README | §6 O1 指标可作压测观测口 | 步骤：对课表查询接口 200 并发 5min，记录 QPS/P95 写 README；证据：聚合报告导出 |
| 回滚演练（resultDefinition 第 8 项点名，#6 原文门禁未列——登记为 D-3 增强项） | §7 回滚步骤 | 步骤：staging 部署 v2 后演练回滚——Nginx upstream 指回 v1 蓝组→reload→跑 S8 冒烟断言全过→回退耗时记录；证据：演练时间线（开始/切换完成/冒烟通过三时刻）与旧组容器列表 |

---

## 9. 风险表（6 项）

| # | 风险 | 触发 | 影响 | 兜底 | 验证方法 |
|---|---|---|---|---|---|
| R1 | 密钥泄露 | 误提交 .env / 日志打印密钥 | JWT/DB/LLM 凭据外泄 | §4.2 三道防线；泄露后立即轮换 Secrets+filter-repo 清史 | S6 Trivy secret 扫描演练：塞假 key 提交到分支，断言 S6 阻断 |
| R2 | 迁移锁表 | 大表 ALTER 在 prod 执行 | confirm 卡死、唯一索引兜底失效窗口 | 兼容规则限制 DDL 形态；小表（9 表数据量小）风险本就低；破坏性迁移走停写窗口 | test 环境全量迁移演练计时，>30s 的 DDL 改写 |
| R3 | 启动顺序错乱 | compose 健康检查缺失，应用先于 MySQL 起 | 启动失败循环重启 | §5 depends_on service_healthy 全链；应用侧重试连接 60s | compose down 后 up，断言应用首次 ready 一次成功 |
| R4 | LLM 配额耗尽/超时 | E14 余额尽或限流 | AI 模块不可用 | 未配置/失败走 #9 降级（DEGRADED）；O7 告警提前发现 | 拔掉 Key 断言 ai/health=DEGRADED 且核心排课流程不受影响 |
| R5 | 镜像膨胀 | 依赖误入运行段/缓存层失效 | 部署变慢、磁盘占满 | §2 体积目标 <300MB；CI 输出镜像体积进报告 | 每次 S6 比对体积，超 20% 阻断并出报告 |
| R6 | 单机磁盘耗尽（日志/镜像/DLQ 堆积） | 长期运行未清理 | MySQL/Redis 写失败 | json-file 上限 + Docker prune 定时 + #10 M4 DLQ 告警 | df 阈值 80% 告警演练 |

---

## 10. 与上游对齐与差异清单

| 编号 | 差异/对齐点 | 说明与归属 |
|---|---|---|
| A-1 | 与 #1 定稿 :26-27 组件职责对齐 | Redis/MQ/MySQL/应用的角色与本文 §1.2 一一对应，无差异 |
| A-2 | 与 #6 GATE-W7 对齐 | §8 五条逐条落点，无差异 |
| A-3 | 与 #10 边界对齐 | #10 §5/§7 声明留给 W7 的 compose 参数与 CI 集成环境，本文 §1.2/§3 S5 承接，无重复 |
| A-4 | 与 #9 边界对齐 | #9 §8 留给 W7 的四项（ES 编排/HTTPS/评测 CI 定时/LLM Key）在本文 §1.2/§1.3/§3/§4.1 E14 承接；**评测 CI 定时跑**：#9 定义执行方式，本卡预留 S9 同款 Environment 定时触发位，验收后若 #9 有变更在 1 轮内更新（差异清单机制） |
| D-1 | 冒烟链路比门禁多了「健康检查前置步」 | 门禁只列登录→generate→confirm→课表查询；本设计 S8 前置 health 断言以便失败快速归因，属增强不属冲突 |
| D-2 | #9 尚未验收（in_progress） | E15 默认值、ES 具体参数以 #9 验收版为准，本文先占位并标注来源；不阻塞本卡验收 |
| D-3 | 回滚演练是 resultDefinition 第 8 项点名要求，#6 GATE-W7 原文未列 | 已作为第 6 行补进 §8 给验收步骤；属增强，非与 #6 冲突 |

---

## 11. 自检

| 检查项 | 要求 | 实测 | 方法（可复跑） |
|---|---|---|---|
| Mermaid 拓扑图 | ≥1 | 1（§1.1，三环境合一图） | `Select-String '^```mermaid'`（注：本文档仅 §1.1 一处围栏） |
| 三环境差异表/端口卷资源清单 | 有 | §1.2 服务表 7 行、§1.3 差异表 7 维度 | 清点表行 |
| CI 阶段 | ≥8 | 10（S1–S10） | `Select-String '^\| S\d+ \|'` 计数 |
| 环境变量 | ≥15 | 17（E1–E17，密钥标记 5 项：E5/E8/E11/E13/E14） | `Select-String '^\| E\d+ \|'` 计数 |
| 可观测指标 | ≥6 | 8（O1–O8） | `Select-String '^\| O\d+ \|'` 计数 |
| 告警阈值 | ≥4 | 8（随 O1–O8 逐条给出） | 同上 |
| 风险 | ≥5 | 6（R1–R6，各含触发/影响/兜底/验证） | `Select-String '^\| R\d+ \|'` 计数 |
| 门禁对齐 | 逐条 | §8 共 6 行：#6 GATE-W7 原文五条全落点 + 回滚演练（D-3 增强项） | 清点 §8 表数据行 |
| 边界 | 仅新增本文档 | 本次变更仅 docs/11_deploy_ci_design/ 下 1 个文件；未写 Dockerfile/compose/CI 脚本/业务代码；未改 #1/#5/#6/#9/#10 | `git status --short` 核对 |

**声明**：本文档为设计文档，全文不含可执行的 Dockerfile/compose/CI 脚本（§2/§3/§5 只给规格与参数表）；未修改 docs/01/05/06/09/10 下任何文件。
