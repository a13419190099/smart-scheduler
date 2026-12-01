# 贡献指南（Conventional Commits）

> 本项目提交信息遵循 [Conventional Commits](https://www.conventionalcommits.org/zh-hans/v1.0.0/) 规范。每条提交信息 = 类型(范围): 简短描述。

## 提交格式

```text
<type>(<scope>): <subject>

[可选正文：说明为什么改，而不是改了什么]
```

- **type（必填）**，常用类型：

| 类型 | 用途 |
| --- | --- |
| feat | 新功能（图书 CRUD、借阅流程等） |
| fix | 修 bug |
| docs | 只改文档（验收标准、README 等） |
| refactor | 不改行为的重构 |
| test | 新增/修改测试 |
| chore | 构建、依赖、配置、.gitignore 等杂项 |

- **scope（可选）**：改动范围，用模块名小写，如 `user` / `book` / `borrow` / `docs`。
- **subject（必填）**：祈使句、不以句号结尾、≤50 字，中文即可。
- 一个提交只做一件事：功能与无关的格式调整不要混在一起。

## 提交示例

```text
feat(book): 实现图书分页查询与标题关键字过滤

fix(borrow): 并发借书时库存扣减超发，改用数据库行锁
docs(spec): 验收标准补充 TX-2 并发场景复现步骤
chore: 忽略 IDEA 与 Maven 构建产物
```

## 分支与流程（练手项目精简版）

- 主分支 `main` 保持可运行；日常开发可直接在 `main` 上提交小步提交，或开 `feat/xxx` 分支后合并。
- 提交前：`mvn test` 通过再提交；禁止把 `target/`、日志、IDE 配置提交进库（.gitignore 已覆盖）。
- 首次提交示例：`docs: 初始化仓库，添加验收标准与贡献指南`。
