# 智能排课系统（Guanlan Smart Scheduler）

面向高校排课场景的前后端分离系统：按教师、教室、时段、连堂等约束自动排课，排不下时给出「哪门课、因为什么排不下」；内置排课规章问答，答案带条款号与原文出处，检索不到依据就拒答。

**技术栈**：Spring Boot 3 · MyBatis-Plus · MySQL 8 · Redis · RabbitMQ · JWT · Vue 3 · Element Plus · DeepSeek（RAG）· Docker Compose

**规模**：10 个业务模块 / 49 个接口 / 9 张表 / 10 个页面

**验收结果**：单元测试 7/7 · 接口测试 57/57 · 页面端到端 26/26 · 代码走查 54 个检查点，查出 8 个缺陷并全部修复补回归

**分工说明**：架构、接口与页面设计、排课算法、测试方案、验收标准由 DeepSeek Harness（观澜）的多 Agent 协作产出；代码实现与缺陷修复由 WorkBuddy 完成；需求边界、完成标准与逐条验收由本人负责。设计与验收文档在 `docs/` 下，保留任务编号与评审记录。

## 界面截图

课表周视图（7×12 网格，可按教师/教室筛选）。橙色格子是**预览未落库**状态，上方排课报告给出本次运行结果：

![课表与排课报告](docs/screenshots/02-schedule.png)

规章问答——答得出时给出条款号、来源学校与相似度，不依赖模型自由发挥：

![AI 问答带条款引用](docs/screenshots/04-ai-answer.png)

答不出时**不编**，直接说明超出知识库范围并建议咨询教务处（右下角 `refuse` 是后端返回的模式标记）：

![AI 拒答](docs/screenshots/05-ai-refuse.png)

## 架构概览

```mermaid
flowchart TD
    U["浏览器<br/>Vue 3 + Element Plus<br/>10 个页面"] -->|HTTP /api| N["Nginx<br/>静态资源 + 反向代理"]
    N --> A["Spring Boot 3<br/>10 个模块 / 49 个接口"]
    A -->|MyBatis-Plus| DB[("MySQL 8<br/>9 张表")]
    A -->|缓存与会话| R[("Redis")]
    A -->|同步调用| P["排课引擎<br/>R1–R13 硬软约束<br/>贪心分配 + 回溯<br/>返回未落位原因"]
    A -->|审计日志投递| MQ["RabbitMQ<br/>审计队列"]
    MQ -->|异步消费落库| DB
    A -->|规章检索| AI["DeepSeek API<br/>命中返回条款号与原文<br/>未命中直接拒答"]
```

排课主流程——关键设计是**排不下时给出原因，而不是抛一个报错**：

```mermaid
flowchart TD
    S["提交排课请求"] --> C1{"硬约束 R1–R7<br/>教师 / 教室 / 时段<br/>是否冲突"}
    C1 -->|冲突| RJ["拒绝并返回<br/>具体冲突明细"]
    C1 -->|通过| G["贪心分配<br/>按时段优先级落位"]
    G --> C2{"全部课落位?"}
    C2 -->|是| OK["生成课表<br/>写审计日志"]
    C2 -->|否| BT["回溯：释放冲突<br/>换时段重排"]
    BT --> C3{"达到回溯上限?"}
    C3 -->|否| C2
    C3 -->|是| RP["输出排课报告<br/>哪门课 / 因为什么排不下"]
```

## 一、快速启动

两种跑法，按场景选：

| 方式 | 适合场景 | 需要什么 |
|---|---|---|
| **A. 全栈容器化** | 演示、交付、截图 | 只要 Docker Desktop |
| **B. 本地裸跑** | 改代码调试（热更新） | JDK 17 + Maven + Node + MySQL |

---

### 方式 A：一条命令起全站（Docker）

**前置条件**：Docker Desktop 已启动（等右下角鲸鱼图标变绿）。

```bash
git clone https://github.com/a13419190099/smart-scheduler.git
cd smart-scheduler
cp .env.example .env           # 首次：生成环境变量文件（可留空用默认值）
docker compose up -d --build   # 构建镜像并启动 5 个服务
```

首次构建要下载 Maven / Node 依赖，约 3–8 分钟；之后改代码再构建会命中层缓存，快很多。

```bash
docker compose ps           # 5 个服务是否都 Up / healthy
docker compose logs -f app  # 跟踪后端日志
docker compose down         # 停止（保留数据卷）
docker compose down -v      # 停止并删除数据卷（重置数据库）
```

打开 **http://localhost**，用 `admin / admin123` 登录。

**端口分配**

| 宿主机 | 服务 | 说明 |
|---|---|---|
| 80 | frontend | nginx 托管 Vue 构建产物，并把 `/api` 反代给后端 |
| 8081 | app | Spring Boot；接口文档 http://localhost:8081/doc.html |
| 3307 | mysql | **故意错开 3306**——宿主机已装的 MySQL 占着 3306，直接映射会启动失败 |
| 6379 | redis | 排课预览缓存（TTL 30 分钟） |
| 5672 / 15672 | rabbitmq | AMQP / 管理后台（guest/guest） |

**容器化的三个关键设计**

1. **前端不写死后端地址**：请求走相对路径 `/api/**`。开发时由 Vite 的 `server.proxy` 转发到 8081，容器里由 nginx 反代到 `app:8081`。同一份代码两种环境都成立，且生产环境同源、不依赖 CORS。
2. **镜像分层缓存**：后端 Dockerfile 先只 COPY `pom.xml` 拉依赖，前端先 COPY `package*.json` 装包，再 COPY 源码。这样只改业务代码时不会重下几百兆依赖。
3. **非 root 运行 + 健康检查**：后端以 `app` 用户运行，容器内用 `/v3/api-docs` 探活（匿名可达且稳定 200，比打登录接口可靠——后者 GET 会返回 405 导致误判）。

**关于数据库数据（重要）**

容器里的 MySQL 是一个**全新空库**，首次启动时由后端执行 `schema.sql` 建表并灌入演示数据（3 门课程、2 位教师、3 间教室、学期、约束规则）。

**本机裸跑（3306）产生的排课记录不会自动迁移。** 需要延续旧数据就导出再导入：

```bash
mysqldump -u root -p123456 scheduler > backup.sql
docker exec -i scheduler-mysql mysql -uroot -p123456 scheduler < backup.sql
```

**DeepSeek Key**：容器内读不到本机 `week0-chatbot/.env` 里已有的 Key，要写进项目根的 `.env`（已被 `.gitignore` 忽略）：

```
DEEPSEEK_API_KEY=sk-xxxx
```

留空则 AI 问答自动降级为模板模式（直接引用知识库条款原文作答），功能不中断。

**国内网络拉不到镜像怎么办**

首次 `--build` 报下面这类错，是 Docker Hub 认证服务被网络阻断，不是 Dockerfile 的问题：

```
failed to fetch oauth token: Post "https://auth.docker.io/token": Bad Gateway
```

解决方式是在 Docker Desktop 配置镜像加速源（只改你本机 Docker 配置，不影响项目文件）：

1. 打开 Docker Desktop → 右上角齿轮 **Settings** → 左侧 **Docker Engine**
2. 在 JSON 里加一段 `registry-mirrors`，点 **Apply & restart**：

```json
"registry-mirrors": [
  "https://docker.m.daocloud.io",
  "https://docker.1ms.run"
]
```

3. 重启后在终端确认已生效：

```bash
docker info | grep -A3 "Registry Mirrors"
```

生效后再执行 `docker compose up -d --build` 即可。本项目需要的 7 个基础镜像：`maven:3.9-eclipse-temurin-17`、`eclipse-temurin:17-jre-alpine`、`node:20-alpine`、`nginx:1.27-alpine`、`mysql:8.4`、`redis:7-alpine`、`rabbitmq:3.13-management-alpine`。

---

### 方式 B：本地裸跑（改代码调试用）

**前置条件**

- JDK 17、Maven 3.9+、Node 18+、MySQL 8（本机 3306，库 `scheduler`）
- Docker Desktop（**可选**，仅用于 Redis/RabbitMQ；不启动也能跑，会自动降级到内存缓存 + 同步入库）

#### 1. 启动中间件（可选）

```bash
# 先手动双击启动 Docker Desktop，等右下角鲸鱼图标变绿，再执行：
cd smart-scheduler
docker compose up -d redis rabbitmq      # 只起中间件，不构建应用镜像
```

> 不需要再带 `-p scheduler`：`docker-compose.yml` 顶层已写 `name: scheduler`，规避了目录名带空格导致的项目名为空。
>
> 启动后：Redis 6379、RabbitMQ 5672 / 管理后台 http://localhost:15672（guest/guest）

#### 2. 启动后端

```bash
cd smart-scheduler
mvn spring-boot:run
```

启动在 **8081** 端口，`schema.sql` 每次启动幂等执行（建表 + 初始化演示数据）。

#### 3. 启动前端

```bash
cd smart-scheduler/frontend
npm install          # 首次运行
npm run dev
```

打开 **http://localhost:5173**，用 `admin / admin123` 登录。

> 前端请求走相对路径，由 `vite.config.js` 里的 `server.proxy` 把 `/api` 转发到 8081，所以开发时不依赖后端 CORS。

### 演示账号

| 用户名 | 密码 | 角色 |
|---|---|---|
| admin | admin123 | ADMIN（全部权限） |

首次登录后密码哈希会自动从明文升级为 BCrypt。DeepSeek API Key 从本机 `week0-chatbot/.env` 自动读取，未配置时 AI 问答降级为模板模式（仍可回答，答案由条款原文拼接）。

## 二、功能清单

### 后端（49 条接口，覆盖 10 个模块）

| 模块 | 内容 |
|---|---|
| 认证 | 登录、刷新、当前用户、退出；JWT 双令牌（access 2h / refresh 7d）、BCrypt 密码 |
| 用户/角色 | CRUD、改密码、删除角色时检查用户引用（409 拒绝） |
| 教师/教室/课程/学期/约束 | CRUD + 详情回显 + 空闲时段查询（按定稿 49 条接口） |
| 排课核心 | 贪心 + 回溯 DFS（5 万节点 / 3 秒预算）、R1–R8 硬规则、R10–R13 软规则、WeekSpan 多段周次、部分重叠冲突检测、无解归因报告 |
| 排课业务 | generate 预览（不落库）→ confirm 单事务落库 → PUT 微调（先冲突检测 + version 乐观锁）→ 取消物理删除释放槽位 |
| AI 问答 | RAG：本地知识库按条款切片 + 中文 bigram 混合召回 + DeepSeek 生成 + 阈值/话术双重拒答；回答附条款号与来源 URL 可点开；反馈接口 |
| 审计日志 | 分页查询；写操作记录操作人/对象/详情 |
| 文档 | Knife4j：http://localhost:8081/doc.html |

### 前端（Vue 3 + Vite + Element Plus + Pinia + vue-router）

登录页、主布局、课表周视图网格（7×12，可按教师/教室筛选）、生成预览→确认→微调→取消全流程、排课报告（未落位原因）、教师/教室/课程/学期/约束/用户/角色 CRUD 页、审计日志页、AI 问答页（带示例问题、条款引用链接、反馈按钮）。

## 三、验证

```bash
# 后端单元测试（7 项：算法 8.1/8.2/8.3 场景 + 回溯绕开已有排课回归）
cd smart-scheduler && mvn test

# 后端接口端到端（57 项，含 8 个漏洞的回归断言）
python tests/e2e_check.py

# 前端 UI 端到端（26 项，需前端已在跑）
node tests/ui_check.mjs                                  # 本地开发，打 5173
UI_BASE=http://127.0.0.1 node tests/ui_check.mjs         # 容器部署，打 nginx 80
```

最近一次全量结果（2026-12-01，容器化改造后回归）：单元测试 7/7、接口端到端 57/57、UI 26/26，全部通过。

> 这三个数字都是在**容器里**跑出来的（`docker compose up` 之后），不是本机裸跑。
> 容器是干净空库，因此也顺带验明了测试用例不依赖本地残留数据。

### 容器化相关验证（2026-12-01 全流程实测）

| 验证项 | 结果 |
|---|---|
| `docker compose config` 静态校验（服务、端口、健康检查、依赖顺序） | ✅ 通过 |
| 后端 jar 独立启动（模拟容器 ENTRYPOINT 的 `java -jar`） | ✅ 登录接口返回 200 |
| 健康检查端点 `/v3/api-docs`（Dockerfile HEALTHCHECK 目标） | ✅ HTTP 200，不会误判不健康 |
| 前端相对路径 + Vite 代理链路 | ✅ 无 token 返回 401、带 token 返回 200 + 数据 |
| `docker compose build` 实际构建 | ✅ 两个镜像均产出（app 多阶段 → JRE 运行层，frontend → nginx） |
| `docker compose up -d` 五服务就绪 | ✅ 5/5 全部 `healthy`（mysql/redis/rabbitmq/app/frontend） |
| 直连 8081 登录 | ✅ HTTP 200，返回 accessToken |
| 经 nginx 80 反代登录（`/api` → app:8081） | ✅ HTTP 200，与直连一致 |
| 容器内建表 + 种子数据 | ✅ 9 张表齐全，teacher/classroom/course/term/role/user 均有数据 |
| 容器环境接口端到端 | ✅ **57/57** |
| 容器 nginx 前端 UI 端到端 | ✅ **26/26**（`UI_BASE=http://127.0.0.1 node tests/ui_check.mjs`） |
| Redis 真实生效（非降级内存） | ✅ `/api/ai/health` 返回 `cacheMode=redis`；`redis-cli` 可见 `scheduler:preview:*` 键，TTL 约 30 分钟 |
| RabbitMQ 异步审计生效 | ✅ `/api/ai/health` 返回 `mqActive=true`；审计日志落库且 `operator_id` 正确 |
| DeepSeek 真实调用（非模板兜底） | ✅ 返回 `mode=deepseek`，答案带条款引用 |
| 容器知识库切片加载 | ✅ `knowledgeChunks=13`（`.dockerignore` 未误排 `.md`） |

复现命令：

```bash
docker compose build      # 只构建镜像
docker compose up -d      # 构建并启动
docker compose ps         # 确认 5 个服务都 Up / healthy
```

## 四、与详细设计文档的偏差（如实说明）

本项目以"核心可运行"为优先，W5/W6 详细设计中的部分进阶机制**尚未实现**，列出以便判断是否需要继续深化：

| 文档 | 设计目标 | 当前实现 | 影响 |
|---|---|---|---|
| W5 RAG | BGE-M3 向量库 + ES8 双路召回 + reranker 重排 | 本地 Markdown + 中文 bigram 检索，无向量库/重排 | 评测集典型题、拒答题实测通过；但语义相近但字面不同的问题召回效果会下降 |
| W5 RAG | qwen-turbo 备胎模型、答案缓存 `ai:ans:*` | 仅 DeepSeek 单模型，无答案缓存 | 单点依赖、重复问题无缓存加速 |
| W6 MQ | topic 交换机 + retry/DLX/DLQ + 本地消息表 + 幂等 | direct 交换机 + 单队列，失败同步降级 | 消息重试与死信补齐机制缺失，但审计日志不会丢（降级同步入库） |
| W6 Redis | 14 类 key（refresh 白名单、幂等锁、缓存防护等） | 仅 preview 预览缓存（TTL 30 分钟） | refresh 令牌吊销、confirm 分布式锁未实现 |
| W4 | 审计主写必须在事务内，MQ 仅异步副本 | 审计经 MQ 异步入库，MQ 挂时降级同步 | 异步模式下存在极短延迟；已通过降级保证不丢 |
| W4 | Result 含 traceId/timestamp、schedule 生成列 | 统一 Result 仅 code/message/data | 链路追踪字段缺失 |

上述偏差**不影响系统按定稿接口正常运行和演示**；如需严格对齐 W5/W6（尤其向量检索与 MQ 可靠性），可作为下一阶段继续深化。

## 五、已修复的关键问题

### 第一阶段：搭建与联调

1. **MyBatis-Plus starter 版本坑**：普通 starter 传递 `mybatis-spring 2.1.2` 与 Spring Boot 3 的 Spring 6.1 不兼容，启动报 `factoryBeanObjectType` 类型错误；换 `mybatis-plus-spring-boot3-starter` 解决。
2. **文档口径冲突**：架构定稿区间重叠用严格不等号，算法文档明确含端点（1–2 与 2–3 在第 2 节相交）；按算法语义改为 `<=/>=`，端到端专门加部分重叠断言。
3. **唯一索引与软删除冲突**：CANCELLED 行仍占唯一索引槽位导致重排撞键；取消改为物理删除，操作痕迹留 audit_log。
4. **Vue 3 响应式坑**：`ref([]).unshift(obj)` 后持有原始对象引用更新不触发视图；改为从响应式数组取回对象再改。
5. **ConcurrentHashMap 禁止 null value**：反馈记录初始存 `null` 导致 NPE；改存空串。

### 第二阶段：代码走查发现的 8 个缺陷（全部已修复并回归）

| # | 问题 | 危害 | 修复 |
|---|---|---|---|
| 1 | refresh token 可当 access token 用 | 7 天令牌泄露 = 永久后门，双令牌失效 | `JwtAuthFilter` 解析后校验 `type=access`，否则 401 |
| 2 | 回溯兜底无视已落库课表 | 产出撞场"假成功"预览；部分重叠时 confirm 会落脏数据 | `BacktrackScheduler.backtrack` 接收 `existing` 并预置占用索引；`confirm` 逐行加应用层冲突检测双保险 |
| 3 | 审计日志无操作人 | 无法追溯谁改了课表 | `AuditLogPublisher.publish` 在同步调用栈从 `UserContext` 补 `operatorId`（异步消费线程上下文已清空，必须在发布前取） |
| 4 | MQ/Redis 降级后永不恢复 | Docker 后启动仍走同步/内存，扩展失效 | 降级后 30 秒冷却探测，成功自动恢复异步/Redis 模式 |
| 5 | 微调接口分字段缺省 NPE | 局部更新直接 500 | DTO 去掉时间字段 `@NotNull`（仅 version 必填）+ Service 用数据库原值兜底 |
| 6 | 课程无学期归属 + 重复 confirm 追加排课 | 跨学期混排、同课程重复排课 | `course` 表加 `term_id`（含存量迁移）；generate 按学期过滤 + 扣除已排学时，排满则跳过 |
| 7 | 每次 AI 提问 new WebClient | 连接无法复用，高频下耗尽 FD | 单例 `WebClient` Bean 注入，全局共享连接池 |
| 8 | 预览/反馈内存缓存无界增长 | 长时间运行内存泄漏 | put 时惰性清理过期条目（预览 30 分钟 / 反馈 24 小时） |

对应回归断言已加入 `tests/e2e_check.py`（57 项）和 `SchedulerEngineTest`（7 项，含"回溯绕开已有排课"场景）。

### 第三阶段：容器化实测发现（此前本地从未触发）

| # | 问题 | 危害 | 修复 |
|---|---|---|---|
| 9 | 预览快照写 Redis 全部失败并静默降级 | 本地没起 Redis，一直走内存分支，**从没暴露**；真正上容器后 TTL、跨实例共享全部失效，只剩单机内存 | 根因是 Java 原生序列化要求整条引用链都 `Serializable`，而 `SchedulePreviewVO.draft` 的 `List<ScheduleVO>` 漏了。改用 **Jackson JSON** 存储：不再有"漏一个字段就运行时崩"的隐患，且 `redis-cli get` 可直接读懂内容 |

**顺带修掉的判定逻辑错误**：原 `get()` 把任何异常都当"Redis 挂了"，于是"缓存内容解析失败"也会触发降级并冻结 30 秒。现在把**序列化/解析失败**和**连接失败**分开处理——前者删掉该 key 按未命中返回（不降级），后者才进入冷却。这个区分很重要：脏数据是数据问题，不该被误判成中间件故障。

> 该缺陷能发现，正是因为把"是否真用上 Redis"做成了可观测项（`/api/ai/health` 的 `cacheMode` + `redis-cli --scan` 双向核对），而不是只看接口返回 200。只看功能是否可用，降级后的系统同样是"可用"的。

**同时修掉的两个测试自身缺陷**（它们此前一直"假通过"）：

1. **e2e 依赖本地残留数据**：审计日志列表原本要求 `count >= 1`，但它被检查在所有"会产生审计事件"的操作之前。本机库有历史记录所以一直过，换成干净容器库必然是 0 条 → 报假失败。改为此处只断言"接口可读"，内容断言保留在确认落库之后（那里还会校验 `operatorId`）。
2. **UI 只断言表头**：课表页原本只检查"周一"这个表头存在，网格渲染逻辑坏掉也照样通过；截图又是跳转后立刻拍的，拍到的是数据未返回的空网格。现在改为用「标题里的条数」与「表格实际行数」互相校验，并在有排课时要求网格里必须出现课程块。

> **Redis/RabbitMQ 优雅降级**仍保留：中间件未启动时自动退回内存缓存/同步入库，核心功能永远可用；与上面第 4 条的"冷却恢复"配合，先降级保可用、再探测求恢复。

## 六、目录结构

```
smart-scheduler
├── docs/                    # 需求/架构/算法/评测/RAG/MQ/部署设计文档
├── src/main/java/com/guanlan/scheduler/
│   ├── controller/          # REST 接口
│   ├── service/             # 业务 + 排课算法 + RAG + 缓存/MQ
│   ├── entity / mapper / dto / config / security / common
├── src/main/resources/
│   ├── schema.sql           # 9 张表 + 演示数据
│   ├── knowledge/           # RAG 知识库（.md，勿被 .dockerignore 排除）
│   └── application.yml
├── frontend/                # Vue 3 前端
│   ├── Dockerfile           # node 构建 → nginx 托管
│   └── nginx.conf           # SPA 回退 + /api 反代
├── tests/                   # e2e_check.py + ui_check.mjs
├── Dockerfile               # 后端镜像（Maven 构建 → JRE 运行，多阶段）
├── .dockerignore            # 后端构建上下文排除清单
├── docker-compose.yml       # 5 服务编排：mysql/redis/rabbitmq/app/frontend
├── .env.example             # 环境变量模板（复制为 .env 使用）
└── README.md
```
