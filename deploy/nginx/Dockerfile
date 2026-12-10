# syntax=docker/dockerfile:1
# 前端 + Nginx 镜像。构建上下文是仓库根目录：docker build -f deploy/nginx/Dockerfile .
FROM node:22-alpine AS build
WORKDIR /src
# 先只拷依赖清单：依赖没变时 npm ci 这一层直接用缓存
COPY frontend/package.json frontend/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

FROM nginx:1.27-alpine
COPY deploy/nginx/default.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/dist /usr/share/nginx/html
