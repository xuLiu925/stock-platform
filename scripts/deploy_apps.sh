#!/usr/bin/env bash
# 部署 Java 服务到 R730（容器）。只同步源码，在服务器上构建镜像；不会动中间件和数据。
# 用法（Git Bash，在项目根目录）：
#   bash scripts/deploy_apps.sh            # 同步源码并构建镜像（不启动）
#   bash scripts/deploy_apps.sh --up       # 构建后启动 / 滚动更新，并等健康检查通过
#   bash scripts/deploy_apps.sh --up gateway stock-app   # 只更新指定服务
# 前提：R730 的 /data/stock-platform/.env 里有 NACOS_PASSWORD、GATEWAY_JWT_SECRET（由你自己填写）。
set -euo pipefail

HOST="${R730_HOST:-$(cat "$(dirname "$0")/.r730_host" 2>/dev/null || true)}"
[[ -n "$HOST" ]] || { echo "请设置 R730_HOST 或创建 scripts/.r730_host" >&2; exit 1; }
SRC="/data/stock-platform/app-src"   # 构建上下文单独一个目录，不把数据目录（mysql/、elasticsearch/…）带进去
UP=""; if [[ "${1:-}" == "--up" ]]; then UP=1; shift; fi
SERVICES="$*"

cd "$(dirname "$0")/.."
MODULES="stock-common stock-app filing-service backtest-service collect-service alert-service gateway frontend"
# 用 git ls-files 打包：已跟踪 + 未跟踪但没被忽略的文件。被 .gitignore 忽略的 application-local.yml、target/ 不会带上
git ls-files -z -co --exclude-standard pom.xml Dockerfile .dockerignore deploy $MODULES \
  | tar czf - --null -T - \
  | ssh -o BatchMode=yes "$HOST" "rm -rf $SRC.new && mkdir -p $SRC.new && tar xzf - -C $SRC.new && rm -rf $SRC && mv $SRC.new $SRC"
echo "源码已同步到 $HOST:$SRC（$(git rev-parse --short HEAD)$(git diff --quiet || echo '，含未提交的改动'))"

COMPOSE="docker compose -p stock-platform-apps -f deploy/docker-compose.apps.yml --env-file /data/stock-platform/.env"
# 构建阶段用不到密钥，但 compose 会先校验整个文件里的变量；给两个必填项一个占位值，只用于 build，不会进镜像
ssh -o BatchMode=yes "$HOST" "cd $SRC && NACOS_PASSWORD=build-only GATEWAY_JWT_SECRET=build-only DOCKER_BUILDKIT=1 $COMPOSE build $SERVICES"
if [[ -n "$UP" ]]; then
  ssh -o BatchMode=yes "$HOST" "cd $SRC && $COMPOSE up -d --wait --wait-timeout 180 $SERVICES && $COMPOSE ps"
fi
