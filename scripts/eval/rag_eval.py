"""RAG 评测（只用标准库）。评测集：scripts/eval/rag_eval_set.json。

用法（公告服务 filing-service 在本地 8082 运行；地址可用环境变量 FILING_BASE 改）：
    python scripts/eval/rag_eval.py retrieval                # 检索评测：每题几秒（查询改写要调一次大模型）
    python scripts/eval/rag_eval.py retrieval --no-rewrite   # 关掉查询改写做对比
    python scripts/eval/rag_eval.py answer                   # 端到端：每题几十秒（CPU 推理），36 题约半小时
    python scripts/eval/rag_eval.py answer --only jpm-awm-ni,nvda-ceo

指标
  检索（只算有答案的题）：
    - Hit@k：融合后前 k 段里有 gold 段落的题目占比。k=5 就是实际放进提示词的资料数；
    - MRR@5：gold 段落名次的倒数的平均值（第 1 名得 1，第 2 名得 0.5，不在前 5 得 0）；
    - BM25 / 向量单路的 Hit@5、Hit@20：从融合前每一路的名次算（接口取满 60 条时能拿到每一路的名次）。
  回答：
    - 答对：回答里出现了标准答案（任一写法）；
    - 引用正确：引用的资料里至少有一段是 gold 段落（答对但引用错 = 碰巧答对或资料张冠李戴）；
    - 错误拒答：有答案的题却回答“没有找到”；
    - 无答案题：正确回答“没有找到”的占比。
结果同时写到 scripts/eval/results/ 下的 JSON 文件，方便改动前后对比。
"""
import argparse
import datetime
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

# 公告接口在公告服务 filing-service（8082）；加了网关后可以设 FILING_BASE 走网关
BASE = os.environ.get("FILING_BASE", "http://127.0.0.1:8082/api/filings")
HERE = os.path.dirname(os.path.abspath(__file__))
NOT_FOUND = "公告中没有找到相关信息"


def post(path, body, timeout=900):
    req = urllib.request.Request(BASE + path, data=json.dumps(body).encode(), method="POST",
                                 headers={"Content-Type": "application/json"})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                d = json.loads(resp.read())
            break
        except urllib.error.HTTPError:
            raise                      # 服务端返回了错误，重试没有意义
        except urllib.error.URLError:  # 连不上（实测 Windows 上偶尔出现一次连接超时），隔几秒再试
            if attempt == 2:
                raise
            time.sleep(5)
    if d.get("code") != 0:
        raise RuntimeError(f"{path}: {d}")
    return d["data"]


def norm_text(s):
    return re.sub(r"\s+", " ", s or "").lower()


def norm_answer(s):
    return re.sub(r"[\s,，]", "", s or "").lower()


def is_gold(chunk, q):
    text = norm_text(chunk["text"])
    for g in q["gold"]:
        if g.get("form") and chunk["form"] != g["form"]:
            continue
        if g.get("filing_date") and chunk["filingDate"] != g["filing_date"]:
            continue
        if all(norm_text(s) in text for s in g["contains"]):
            return True
    return False


def retrieve(q, rewrite, top_k=60):
    params = urllib.parse.urlencode({"topK": top_k, "rewrite": str(rewrite).lower()})
    return post(f"/retrieve?{params}", {"question": q["question"], "symbol": q["symbol"]})


def gold_ranks(r, q):
    """返回 gold 段落在融合结果、BM25、向量里的最好名次（没有则 None）和 gold 的 chunkId 集合"""
    fused = bm25 = vec = None
    ids = set()
    for c in r["chunks"]:
        if not is_gold(c, q):
            continue
        ids.add(c["chunkId"])
        fused = c["n"] if fused is None else min(fused, c["n"])
        if c["bm25Rank"] is not None:
            bm25 = c["bm25Rank"] if bm25 is None else min(bm25, c["bm25Rank"])
        if c["vectorRank"] is not None:
            vec = c["vectorRank"] if vec is None else min(vec, c["vectorRank"])
    return fused, bm25, vec, ids


def hit(rank, k):
    return rank is not None and rank <= k


def pct(n, d):
    return f"{n}/{d} ({100.0 * n / d:.0f}%)" if d else "-"


def run_retrieval(questions, rewrite):
    rows = []
    for q in questions:
        if q.get("expect_not_found"):
            continue
        t = time.perf_counter()
        r = retrieve(q, rewrite)
        fused, bm25, vec, _ = gold_ranks(r, q)
        rows.append({"id": q["id"], "lang": q["lang"], "type": q["type"], "fused": fused, "bm25": bm25,
                     "vector": vec, "searchQuery": r["searchQuery"], "period": r.get("period"), "mode": r["mode"],
                     "ms": round((time.perf_counter() - t) * 1000)})
        print(f"{q['id']:22} fused={fused} bm25={bm25} vector={vec} "
              f"{rows[-1]['ms']}ms  q={r['searchQuery'][:60]!r} period={r.get('period')}", flush=True)

    def summary(sub, label):
        n = len(sub)
        if not n:
            return
        mrr = sum(1.0 / x["fused"] for x in sub if hit(x["fused"], 5)) / n
        print(f"{label:10} n={n:2}  Hit@1 {pct(sum(hit(x['fused'], 1) for x in sub), n):12} "
              f"Hit@5 {pct(sum(hit(x['fused'], 5) for x in sub), n):12} MRR@5 {mrr:.2f}  | "
              f"BM25 Hit@5 {pct(sum(hit(x['bm25'], 5) for x in sub), n):12} Hit@20 {pct(sum(hit(x['bm25'], 20) for x in sub), n):12} | "
              f"向量 Hit@5 {pct(sum(hit(x['vector'], 5) for x in sub), n):12} Hit@20 {pct(sum(hit(x['vector'], 20) for x in sub), n)}")

    print(f"\n== 检索评测  rewrite={rewrite}")
    summary(rows, "全部")
    for lang in ("zh", "en"):
        summary([x for x in rows if x["lang"] == lang], f"lang={lang}")
    for typ in ("table", "text", "event"):
        summary([x for x in rows if x["type"] == typ], f"type={typ}")
    miss = [x["id"] for x in rows if not hit(x["fused"], 5)]
    print("前 5 段里没有 gold 的题：", ", ".join(miss) or "无")
    return rows


def run_answer(questions, rewrite):
    rows = []
    for q in questions:
        t = time.perf_counter()
        gold_ids, fused = set(), None
        if not q.get("expect_not_found"):
            fused, _, _, gold_ids = gold_ranks(retrieve(q, rewrite), q)
        try:
            d = post("/ask", {"question": q["question"], "symbol": q["symbol"]})
        except (urllib.error.HTTPError, RuntimeError) as e:
            print(f"{q['id']:22} ERROR {e}", flush=True)
            rows.append({"id": q["id"], "error": str(e)})
            continue
        answer = d["answer"] or ""
        refused = NOT_FOUND in answer
        cited_ids = {s["chunkId"] for s in d["sources"] if s["n"] in d["cited"]}
        row = {"id": q["id"], "lang": q["lang"], "type": q["type"], "answer": answer, "refused": refused,
               "cited": d["cited"], "grounded": d["grounded"], "warnings": d["warnings"], "period": d.get("period"),
               "llmMs": d["llmMs"], "totalMs": round((time.perf_counter() - t) * 1000), "goldRank": fused,
               "citedChunkIds": sorted(cited_ids), "goldChunkIds": sorted(gold_ids)}
        if q.get("expect_not_found"):
            row["correct"] = refused
            verdict = "OK " if refused else "BAD"
        else:
            row["correct"] = any(norm_answer(a) in norm_answer(answer) for a in q["answer_any"])
            row["citeOk"] = bool(cited_ids & gold_ids)
            verdict = ("OK " if row["correct"] else "BAD") + (" cite✓" if row["citeOk"] else " cite✗")
        rows.append(row)
        print(f"{q['id']:22} {verdict} goldRank={fused} {row['totalMs'] / 1000:.0f}s  "
              f"{answer.replace(chr(10), ' ')[:110]}", flush=True)

    pos = [x for x in rows if "citeOk" in x]
    neg = [x for x in rows if x.get("type") == "negative" and "correct" in x]
    print(f"\n== 端到端评测  rewrite={rewrite}")
    print(f"有答案的题 n={len(pos)}  答对 {pct(sum(x['correct'] for x in pos), len(pos))}  "
          f"引用正确 {pct(sum(x['citeOk'] for x in pos), len(pos))}  "
          f"答对且引用正确 {pct(sum(x['correct'] and x['citeOk'] for x in pos), len(pos))}  "
          f"错误拒答 {pct(sum(x['refused'] for x in pos), len(pos))}")
    for lang in ("zh", "en"):
        sub = [x for x in pos if x["lang"] == lang]
        print(f"  lang={lang} 答对 {pct(sum(x['correct'] for x in sub), len(sub))}")
    in_ctx = [x for x in pos if hit(x["goldRank"], 5)]
    print(f"  gold 在前 5 段里的题 n={len(in_ctx)}  答对 {pct(sum(x['correct'] for x in in_ctx), len(in_ctx))}"
          "（检索已经找到时，模型自身的准确率）")
    print(f"无答案的题 n={len(neg)}  正确拒答 {pct(sum(x['correct'] for x in neg), len(neg))}")
    errors = [x["id"] for x in rows if "error" in x]
    if errors:
        print("调用失败：", ", ".join(errors))
    llm = sorted(x["llmMs"] for x in rows if "llmMs" in x and x["llmMs"])
    if llm:
        print(f"大模型耗时 中位数 {llm[len(llm) // 2] / 1000:.1f}s  最长 {llm[-1] / 1000:.1f}s")
    return rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("mode", choices=["retrieval", "answer"])
    ap.add_argument("--no-rewrite", action="store_true", help="关掉查询改写")
    ap.add_argument("--only", help="只跑这些题（逗号分隔的 id）")
    a = ap.parse_args()
    sys.stdout.reconfigure(encoding="utf-8")

    data = json.load(open(os.path.join(HERE, "rag_eval_set.json"), encoding="utf-8"))
    questions = data["questions"]
    if a.only:
        wanted = set(a.only.split(","))
        questions = [q for q in questions if q["id"] in wanted]
    rewrite = not a.no_rewrite

    started = datetime.datetime.now()
    rows = run_retrieval(questions, rewrite) if a.mode == "retrieval" else run_answer(questions, rewrite)

    os.makedirs(os.path.join(HERE, "results"), exist_ok=True)
    name = f"{started:%Y-%m-%d-%H%M}-{a.mode}-{'rewrite' if rewrite else 'norewrite'}.json"
    with open(os.path.join(HERE, "results", name), "w", encoding="utf-8") as f:
        json.dump({"started": started.isoformat(timespec="seconds"), "mode": a.mode, "rewrite": rewrite,
                   "evalSetVersion": data["version"], "rows": rows}, f, ensure_ascii=False, indent=1)
    print("结果已写入 scripts/eval/results/" + name)


if __name__ == "__main__":
    main()
