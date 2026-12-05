"""接口压测（只用标准库）。用法：
    python scripts/bench/api_bench.py <url> [--requests 500] [--concurrency 20] [--header "K: V"]

先预热 20 次，再用线程池发 N 个请求，输出 QPS 和延迟分位数。
注意：结果包含客户端和服务端之间的网络开销；本项目的应用在本地、Redis/MySQL 在 R730（经 SSH 隧道），
所以只在同一条件下对比才有意义。
"""
import argparse
import statistics
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor


def once(url, headers):
    req = urllib.request.Request(url, headers=headers)
    t0 = time.perf_counter()
    with urllib.request.urlopen(req, timeout=30) as resp:
        resp.read()
        status = resp.status
    return (time.perf_counter() - t0) * 1000, status


def pct(sorted_ms, p):
    k = max(0, min(len(sorted_ms) - 1, round(p / 100 * len(sorted_ms)) - 1))
    return sorted_ms[k]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("url")
    ap.add_argument("--requests", type=int, default=500)
    ap.add_argument("--concurrency", type=int, default=20)
    ap.add_argument("--header", action="append", default=[])
    a = ap.parse_args()
    headers = dict(h.split(": ", 1) for h in a.header)

    for _ in range(20):
        once(a.url, headers)

    t0 = time.perf_counter()
    with ThreadPoolExecutor(a.concurrency) as pool:
        results = list(pool.map(lambda _: once(a.url, headers), range(a.requests)))
    elapsed = time.perf_counter() - t0

    ms = sorted(r[0] for r in results)
    errors = sum(1 for r in results if r[1] != 200)
    print(f"requests={a.requests} concurrency={a.concurrency} errors={errors} "
          f"qps={a.requests / elapsed:.0f} avg={statistics.mean(ms):.1f}ms "
          f"p50={pct(ms, 50):.1f}ms p95={pct(ms, 95):.1f}ms p99={pct(ms, 99):.1f}ms max={ms[-1]:.1f}ms")


if __name__ == "__main__":
    main()
