"""公告搜索和问答的实测脚本（只用标准库）。用法：
    python scripts/bench/rag_bench.py search --requests 300 --concurrency 10   # 关键词搜索的吞吐和延迟
    python scripts/bench/rag_bench.py ask                                      # 逐个问题调用问答接口，打印耗时和引用
    python scripts/bench/rag_bench.py ask --stream                             # 流式接口：记录首个 token 的时间

问答是串行执行的：服务端限制同一时间只处理一个问题（Ollama 在 CPU 上推理）。
"""
import argparse
import os
import json
import statistics
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

# 公告接口在公告服务 filing-service（8082）；加了网关后可以设 FILING_BASE 走网关
BASE = os.environ.get("FILING_BASE", "http://127.0.0.1:8082/api/filings")

SEARCH_QUERIES = ["share repurchase", "supply chain risk", "artificial intelligence", "revenue growth",
                  "cybersecurity incident", "foreign exchange", "data center", "dividend",
                  "litigation", "tariffs"]

QUESTIONS = [
    {"question": "苹果最近一个财年回购了多少股票？", "symbol": "AAPL"},
    {"question": "What are the main risks NVIDIA lists about export controls?", "symbol": "NVDA"},
    {"question": "微软的云业务收入增长了多少？", "symbol": "MSFT"},
    {"question": "特斯拉在公告里怎么描述关税的影响？", "symbol": "TSLA"},
    {"question": "摩根大通的净利息收入是多少？", "symbol": "JPM"},
    {"question": "可口可乐最近一个季度的营收是多少？", "symbol": "KO"},
    {"question": "苹果公司 CEO 的年薪是多少？", "symbol": "AAPL"},   # 薪酬在委托书（DEF 14A）里，10-K 不披露：期望回答“没找到”
]


def get(url, timeout=30):
    with urllib.request.urlopen(url, timeout=timeout) as resp:
        return json.loads(resp.read())


def post(url, body, timeout=600):
    req = urllib.request.Request(url, data=json.dumps(body).encode(), method="POST",
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read())


def pct(values, p):
    values = sorted(values)
    return values[min(len(values) - 1, int(len(values) * p))]


def bench_search(n, concurrency):
    latencies, errors, lock = [], [0], threading.Lock()
    counter = iter(range(n))

    def worker():
        while True:
            with lock:
                i = next(counter, None)
            if i is None:
                return
            q = urllib.parse.quote(SEARCH_QUERIES[i % len(SEARCH_QUERIES)])
            t = time.perf_counter()
            try:
                get(f"{BASE}/search?q={q}&size=10")
                with lock:
                    latencies.append((time.perf_counter() - t) * 1000)
            except Exception:
                with lock:
                    errors[0] += 1

    for q in SEARCH_QUERIES:  # 预热
        get(f"{BASE}/search?q={urllib.parse.quote(q)}&size=10")
    t0 = time.perf_counter()
    threads = [threading.Thread(target=worker) for _ in range(concurrency)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    total = time.perf_counter() - t0
    print(f"search requests={n} concurrency={concurrency} errors={errors[0]} "
          f"qps={len(latencies) / total:.0f} p50={pct(latencies, 0.5):.1f}ms p95={pct(latencies, 0.95):.1f}ms "
          f"p99={pct(latencies, 0.99):.1f}ms")


def ask_once(body):
    t = time.perf_counter()
    d = post(f"{BASE}/ask", body)["data"]
    return time.perf_counter() - t, d


def ask_stream(body):
    req = urllib.request.Request(f"{BASE}/ask/stream", data=json.dumps(body).encode(), method="POST",
                                 headers={"Content-Type": "application/json", "Accept": "text/event-stream"})
    t = time.perf_counter()
    first_source = first_token = None
    event, done = None, None
    with urllib.request.urlopen(req, timeout=600) as resp:
        for raw in resp:
            line = raw.decode("utf-8").rstrip("\n")
            if line.startswith("event:"):
                event = line[6:].strip()
            elif line.startswith("data:"):
                now = time.perf_counter() - t
                if event == "sources" and first_source is None:
                    first_source = now
                elif event == "token" and first_token is None:
                    first_token = now
                elif event in ("done", "error"):
                    done = json.loads(line[5:])
                    break
    return time.perf_counter() - t, first_source, first_token, done


def bench_ask(stream):
    for body in QUESTIONS:
        try:
            if stream:
                total, fs, ft, d = ask_stream(body)
                ft_text = f"{ft:.1f}s" if ft is not None else "-"
                print(f"\n[{body['symbol']}] {body['question']}\n  total={total:.1f}s sources_at={fs:.1f}s "
                      f"first_token_at={ft_text}")
            else:
                total, d = ask_once(body)
                print(f"\n[{body['symbol']}] {body['question']}\n  total={total:.1f}s")
        except urllib.error.HTTPError as e:
            print(f"\n[{body['symbol']}] {body['question']}\n  HTTP {e.code}: {e.read().decode()[:200]}")
            continue
        if d is None or "answer" not in d:
            print("  error:", d)
            continue
        print(f"  mode={d['retrievalMode']} retrieveMs={d['retrieveMs']} llmMs={d['llmMs']} "
              f"grounded={d['grounded']} cited={d['cited']} warnings={d['warnings']}")
        print("  answer:", (d["answer"] or "").replace("\n", " ")[:300])
        for s in d["sources"]:
            mark = "*" if s["n"] in d["cited"] else " "
            print(f"   {mark}[{s['n']}] {s['symbol']} {s['form']} {s['filingDate']} {s['section'][:50]} "
                  f"(bm25={s['bm25Rank']}, vector={s['vectorRank']})")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("mode", choices=["search", "ask"])
    ap.add_argument("--requests", type=int, default=300)
    ap.add_argument("--concurrency", type=int, default=10)
    ap.add_argument("--stream", action="store_true")
    a = ap.parse_args()
    if a.mode == "search":
        bench_search(a.requests, a.concurrency)
    else:
        bench_ask(a.stream)


if __name__ == "__main__":
    main()
