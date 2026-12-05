#!/usr/bin/env bash
# 把 compose 文件、采集服务、SQL 脚本同步到 R730 的 /data/stock-platform/。
# 不会覆盖服务器上的 .env、mysql/ 数据目录和 backups/。
# 用法（Git Bash，在项目根目录）：bash scripts/deploy_r730.sh [--up]
set -euo pipefail

# 服务器地址不进 Git：用环境变量 R730_HOST，或者写在 scripts/.r730_host（已忽略），例如 user@server
HOST="${R730_HOST:-$(cat "$(dirname "$0")/.r730_host" 2>/dev/null || true)}"
[[ -n "$HOST" ]] || { echo "请设置 R730_HOST 或创建 scripts/.r730_host" >&2; exit 1; }
DIR="/data/stock-platform"

cd "$(dirname "$0")/.."
tar czf - --exclude=scripts/.r730_host docker-compose.yml .env.example collector-py rocketmq-conf scripts \
  | ssh -o BatchMode=yes "$HOST" "mkdir -p $DIR && tar xzf - -C $DIR"
echo "已同步到 $HOST:$DIR"

if [[ "${1:-}" == "--up" ]]; then
  ssh -o BatchMode=yes "$HOST" "cd $DIR && test -f .env && docker compose up -d --build && docker compose ps"
fi
