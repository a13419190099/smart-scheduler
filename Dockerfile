# ==============================================================
# 智能排课系统 - 后端镜像（多阶段构建）
#
# 阶段一用「Maven + JDK」编译出可执行 jar，阶段二只保留 JRE 运行环境。
# 最终镜像里没有 Maven、没有源码、没有 JDK 编译器，体积从 ~700MB 降到 ~180MB，
# 同时减少攻击面（容器里不存在编译工具链）。
# ==============================================================

# ---------- 阶段一：编译打包 ----------
FROM maven:3.9-eclipse-temurin-17 AS builder
WORKDIR /build

# 先只拷贝 pom.xml 并预拉依赖：Docker 按层缓存，只要 pom 没变，
# 后续改 Java 代码时这一层直接命中缓存，不必重新下载几百兆依赖。
# 末尾 || true 是容错：go-offline 偶尔解析不全（插件动态依赖），
# 但下一阶段 package 会自动补齐，不该因此中断构建。
COPY pom.xml .
RUN mvn -B -q dependency:go-offline || true

COPY src ./src
# 跳过测试：镜像构建阶段只负责产出可运行产物，测试由 CI/本地 mvn test 把关。
RUN mvn -B -q clean package -DskipTests

# ---------- 阶段二：运行 ----------
FROM eclipse-temurin:17-jre-alpine

# tzdata 必须装：alpine 默认不带时区库，不装的话 -Duser.timezone=Asia/Shanghai 会退回 UTC，
# 排课时段和审计日志时间会比北京时间差 8 小时。
# 同时创建非 root 用户 app —— 容器以最小权限运行是生产镜像的基本要求。
RUN apk add --no-cache tzdata \
    && addgroup -S app \
    && adduser -S app -G app

WORKDIR /app
COPY --from=builder /build/target/*.jar app.jar
RUN chown -R app:app /app

USER app

ENV TZ=Asia/Shanghai \
    JAVA_OPTS="-Xms256m -Xmx512m"

EXPOSE 8081

# 健康检查用 /v3/api-docs（匿名可访问、稳定返回 200），
# 比打 /api/auth/login 可靠——后者 GET 会返回 405 导致误判不健康。
# alpine 没装 curl，用 busybox 自带的 wget。
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD wget -q --spider http://127.0.0.1:8081/v3/api-docs || exit 1

# 用 sh -c 是为了让 $JAVA_OPTS 被 shell 展开（exec 形式不会展开变量）；
# 末尾加 exec 把 java 提升为 PID 1，docker stop 的 SIGTERM 才能直达 JVM，实现优雅停机。
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -Duser.timezone=Asia/Shanghai -Dfile.encoding=UTF-8 -jar app.jar"]
