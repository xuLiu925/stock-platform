#!/usr/bin/env bash
# 在 R730 上创建本项目用到的 Topic（Broker 关闭了自动创建 Topic）。可重复执行。
# 用法：bash /data/stock-platform/scripts/rocketmq/create_topics.sh
set -euo pipefail
cd "$(dirname "$0")/../.."

admin() {
  docker compose exec -T rocketmq-broker sh mqadmin "$@" -n rocketmq-namesrv:9876
}

# 回测任务：事务消息（先发半消息，本地事务插入任务成功后才提交）。
# RocketMQ 5.x 的 Topic 带消息类型属性，事务消息要用 TRANSACTION 类型的 Topic。
# 4 个队列：消费者最多 4 个实例并行消费（一个队列同一时刻只分给一个消费者）
admin updateTopic -c DefaultCluster -t backtest-task -r 4 -w 4 -a +message.type=TRANSACTION

# 死信 Topic：消息重试次数用完后进入 %DLQ%消费组。RocketMQ 自动创建的死信 Topic 只有写权限（perm=2），
# 不能被订阅；这里提前建好并给读写权限（perm=6），死信消费者才能把任务标记为失败
admin updateTopic -c DefaultCluster -t %DLQ%backtest-consumer -r 1 -w 1 -p 6

# 公告索引（第 4 阶段）：普通消息。一致性靠 MySQL 状态字段 + 补偿扫描，不需要事务消息
admin updateTopic -c DefaultCluster -t filing-index -r 4 -w 4 -a +message.type=NORMAL
admin updateTopic -c DefaultCluster -t %DLQ%filing-indexer -r 1 -w 1 -p 6

# 行情数据（第 5 阶段，采集服务 → 行情服务）：普通消息，一只股票一条。写入是 upsert，重复消费无害
admin updateTopic -c DefaultCluster -t market-data -r 4 -w 4 -a +message.type=NORMAL
admin updateTopic -c DefaultCluster -t %DLQ%market-data-consumer -r 1 -w 1 -p 6

admin topicList | grep -E 'backtest|filing|market' || true
