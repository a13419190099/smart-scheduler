# ==============================================================
# 智能排课系统 - 前端镜像（多阶段构建）
#
# 阶段一用 Node 把 Vue 源码编译成静态文件（dist），
# 阶段二把这些静态文件交给 nginx 托管，Node 环境不进入最终镜像。
# 最终镜像只有 nginx + 几 MB 静态资源（约 50MB），不含 node_modules（几百 MB）。
# ==============================================================

# ---------- 阶段一：构建静态资源 ----------
FROM node:20-alpine AS builder
WORKDIR /build

# 先拷依赖清单，锁文件不变就能命中缓存层跳过 npm 安装。
# 用 npm ci 而不是 npm install：严格按 package-lock.json 还原版本，构建可复现；
# 若 lock 与 package.json 不一致会直接报错（这是好事，能在构建期暴露依赖漂移）。
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund

COPY . .
RUN npm run build

# ---------- 阶段二：nginx 托管 ----------
FROM nginx:1.27-alpine

# 用自定义配置替换默认站点：默认配置只托管静态文件、不做 SPA 路由回退，
# 直接访问 /schedule 会 404，也不会把 /api 转发给后端容器。
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder /build/dist /usr/share/nginx/html

EXPOSE 80

HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 \
    CMD wget -q --spider http://127.0.0.1/ || exit 1
