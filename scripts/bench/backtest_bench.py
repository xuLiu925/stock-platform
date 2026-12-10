"""回测压测（只用标准库）。用法：
    python scripts/bench/backtest_bench.py --mode seq   --tasks 5    # 一个接一个提交，看单个任务耗时
    python scripts/bench/backtest_bench.py --mode burst --tasks 40   # 一次全部提交，看排队和总吞吐

每个任务：20 只股票（股票池全部）、ma_cross 默认参数、2015-03-02 ~ 2026-12-04。
elapsedMs 是服务端记录的回测计算耗时（加载数据 + 计算 + 组装报告），不含排队时间。
"""
import argparse
import os
import json
import statistics
import time
import urllib.request
import uuid

# 回测服务拆出后在 8083；加网关后可以用环境变量指向网关
BASE = os.environ.get("BACKTEST_BASE", "http://127.0.0.1:8083/api/backtests")
SYMBOLS = ["AAPL", "MSFT", "NVDA", "GOOGL", "AMZN", "META", "TSLA", "BRK.B", "JPM", "V",
           "JNJ", "WMT", "XOM", "KO", "PG", "NFLX", "AMD", "INTC", "DIS", "PFE"]


def call(method, url, user, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers={
        "X-User-Id": str(user), "Content-Type": "application/json", "Idempotency-Key": uuid.uuid4().hex})
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read())["data"]


def submit(user, strategy):
    body = {"strategy": strategy, "symbols": SYMBOLS, "start": "2015-03-02", "end": "2026-12-04"}
    return call("POST", BASE, user, body)["taskId"]


def wait(user, ids, timeout=600):
    done = {}
    t0 = time.perf_counter()
    while len(done) < len(ids) and time.perf_counter() - t0 < timeout:
        for i in ids:
            if i in done:
                continue
            d = call("GET", f"{BASE}/{i}", user)
            if d["status"] in ("SUCCESS", "FAILED"):
                done[i] = (time.perf_counter() - t0, d)
        time.sleep(0.2)
    return done


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--mode", choices=["seq", "burst"], default="seq")
    ap.add_argument("--tasks", type=int, default=5)
    ap.add_argument("--strategy", default="ma_cross")
    ap.add_argument("--user", type=int, default=900)
    a = ap.parse_args()

    if a.mode == "seq":
        elapsed = []
        for _ in range(a.tasks):
            tid = submit(a.user, a.strategy)
            _, d = wait(a.user, [tid])[tid]
            elapsed.append(d["report"]["elapsedMs"] if d["status"] == "SUCCESS" else None)
        print(f"seq tasks={a.tasks} elapsedMs={elapsed} median={statistics.median([e for e in elapsed if e])}")
    else:
        t0 = time.perf_counter()
        ids = [submit(a.user, a.strategy) for _ in range(a.tasks)]
        submit_s = time.perf_counter() - t0
        done = wait(a.user, ids)
        total = time.perf_counter() - t0
        ok = [d for _, d in done.values() if d["status"] == "SUCCESS"]
        el = [d["report"]["elapsedMs"] for d in ok]
        print(f"burst tasks={a.tasks} submitted in {submit_s:.1f}s, all finished in {total:.1f}s, "
              f"success={len(ok)} failed={len(done) - len(ok)} unfinished={len(ids) - len(done)}, "
              f"throughput={len(ok) / total:.2f} tasks/s, elapsedMs median={statistics.median(el) if el else None} "
              f"max={max(el) if el else None}")


if __name__ == "__main__":
    main()
