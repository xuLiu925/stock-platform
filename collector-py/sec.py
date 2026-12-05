"""SEC EDGAR 公告抓取：列出公告、下载正文并转成按章节切分的纯文本。

只负责“取数据 + 转格式”，入库、切块、建索引都在 Java 端（和日线采集的分工一致）。

EDGAR 的访问规则（https://www.sec.gov/os/accessing-edgar-data）：
- 必须带 User-Agent，写明“名字 + 联系邮箱”，否则返回 403；
- 每秒不超过 10 个请求。这里全局限流到每秒约 6 个，留余量。
"""
import logging
import os
import re
import threading
import time
from datetime import date

import requests
from bs4 import BeautifulSoup, NavigableString

log = logging.getLogger("collector.sec")

SEC_USER_AGENT = os.getenv("SEC_USER_AGENT", "").strip()
SEC_MIN_INTERVAL = float(os.getenv("SEC_MIN_INTERVAL_SECONDS", "0.15"))
TICKER_TTL = 24 * 3600
MAX_DOC_BYTES = 15 * 1024 * 1024  # 单个 HTML 上限，防止异常大文件拖垮进程
MAX_EXHIBITS = 2  # 8-K 只带前两个 EX-99 附件（通常是新闻稿）

BLOCK_TAGS = ["p", "div", "br", "tr", "li", "h1", "h2", "h3", "h4", "h5", "h6", "table", "center"]
# 章节标题：独占一行的 "PART II" / "Item 1A. Risk Factors" / "Item 2.02 Results of Operations"
PART_RE = re.compile(r"^PART\s+(I{1,3}|IV)\b\.?", re.I)
ITEM_RE = re.compile(r"^ITEM\s+(\d{1,2}(?:\.\d{2}|[A-C])?)\s*[.:\-—–]?\s*(.{0,120})$", re.I)


class SecError(Exception):
    def __init__(self, message: str, status: int = 502):
        super().__init__(message)
        self.status = status


class _Throttle:
    def __init__(self, interval: float):
        self.interval = interval
        self.lock = threading.Lock()
        self.next_at = 0.0

    def wait(self):
        with self.lock:
            now = time.monotonic()
            delay = self.next_at - now
            self.next_at = max(now, self.next_at) + self.interval
        if delay > 0:
            time.sleep(delay)


_throttle = _Throttle(SEC_MIN_INTERVAL)
_session = requests.Session()
_tickers: dict[str, tuple[int, str]] = {}
_tickers_at = 0.0
_tickers_lock = threading.Lock()


def configured() -> bool:
    return bool(SEC_USER_AGENT)


def _get(url: str) -> requests.Response:
    if not SEC_USER_AGENT:
        raise SecError("SEC_USER_AGENT 未配置（EDGAR 要求 User-Agent 写明名字和联系邮箱）", 503)
    _throttle.wait()
    try:
        resp = _session.get(url, timeout=30, headers={"User-Agent": SEC_USER_AGENT, "Accept-Encoding": "gzip, deflate"})
    except requests.RequestException as e:
        raise SecError(f"sec request failed: {type(e).__name__}: {e}")
    if resp.status_code == 429 or (resp.status_code == 403 and "rate" in resp.text.lower()):
        raise SecError(f"sec rate limited: HTTP {resp.status_code}", 429)
    if resp.status_code == 404:
        raise SecError(f"sec not found: {url}", 404)
    if resp.status_code != 200:
        raise SecError(f"sec HTTP {resp.status_code}: {url}")
    if len(resp.content) > MAX_DOC_BYTES:
        raise SecError(f"document too large: {len(resp.content)} bytes", 413)
    return resp


def lookup(symbol: str) -> tuple[int, str]:
    """股票代码 -> (CIK, 公司名)。SEC 的映射表里 BRK.B 写作 BRK-B。"""
    global _tickers_at
    with _tickers_lock:
        if not _tickers or time.monotonic() - _tickers_at > TICKER_TTL:
            data = _get("https://www.sec.gov/files/company_tickers.json").json()
            _tickers.clear()
            for row in data.values():
                _tickers[row["ticker"].upper()] = (int(row["cik_str"]), row["title"])
            _tickers_at = time.monotonic()
    key = symbol.upper().replace(".", "-")
    if key not in _tickers:
        raise SecError(f"unknown ticker for SEC: {symbol}", 404)
    return _tickers[key]


def _doc_url(cik: int, accession: str, name: str) -> str:
    return f"https://www.sec.gov/Archives/edgar/data/{cik}/{accession.replace('-', '')}/{name}"


def list_filings(symbol: str, forms: set[str], since: date) -> dict:
    cik, company = lookup(symbol)
    data = _get(f"https://data.sec.gov/submissions/CIK{cik:010d}.json").json()
    recent = data["filings"]["recent"]
    out = []
    for i, acc in enumerate(recent["accessionNumber"]):
        form = recent["form"][i]
        filing_date = date.fromisoformat(recent["filingDate"][i])
        if form not in forms or filing_date < since or not recent["primaryDocument"][i]:
            continue
        report = recent["reportDate"][i] or None
        out.append({
            "accessionNo": acc,
            "form": form,
            "filingDate": filing_date.isoformat(),
            "reportDate": report,
            "primaryDocument": recent["primaryDocument"][i],
            "url": _doc_url(cik, acc, recent["primaryDocument"][i]),
            "items": recent.get("items", [""] * len(recent["form"]))[i] or None,
        })
    return {"symbol": symbol.upper(), "cik": cik, "company": company, "filings": out}


def html_to_lines(html: bytes) -> list[str]:
    """HTML -> 逻辑行。

    - 去掉 script/style 和 display:none 的内容（10-K 的 inline XBRL 元数据藏在隐藏 div 里）；
    - 表格每行转成 "a | b | c"，财务数字不会散成很多行；
    - 只在块级元素处换行：EDGAR 的 HTML 常把一句话拆进多个 span，按 span 换行会把句子切碎。
    """
    soup = BeautifulSoup(html, "lxml")
    for t in soup(["script", "style", "ix:header", "head"]):
        t.decompose()
    for t in soup.find_all(style=re.compile(r"display\s*:\s*none", re.I)):
        t.decompose()
    for tr in soup.find_all("tr"):
        cells = [re.sub(r"\s+", " ", c.get_text(" ", strip=True)) for c in tr.find_all(["td", "th"])]
        cells = [c for c in cells if c and c not in ("$", ")", "%", "(")]
        tr.replace_with(NavigableString("\n" + " | ".join(cells) + "\n" if cells else "\n"))
    for t in soup.find_all(BLOCK_TAGS):
        t.insert_after(NavigableString("\n"))
    text = soup.get_text().replace("\xa0", " ").replace("​", "")
    lines = []
    for raw in text.split("\n"):
        line = re.sub(r"[ \t\r\f\v]+", " ", raw).strip()
        if line and not re.fullmatch(r"\d{1,3}|Table of Contents", line, re.I):  # 页码和页眉
            lines.append(line)
    return lines


def split_sections(lines: list[str], default_name: str) -> list[dict]:
    """按 PART / Item 标题切章节。目录（表格行，含 |）和正文里的交叉引用（不在行首）不会被当成标题。"""
    sections, part, name, buf = [], None, default_name, []

    def flush():
        body = "\n".join(buf).strip()
        if body:
            sections.append({"name": name, "text": body})

    for line in lines:
        if "|" not in line and len(line) <= 160:
            m = PART_RE.match(line)
            if m and len(line) < 60:
                part = "Part " + m.group(1).upper()
                continue
            m = ITEM_RE.match(line)
            if m:
                flush()
                buf = []
                title = m.group(2).strip(" .")
                name = " ".join(x for x in (part, "Item " + m.group(1).upper(), title) if x)
                continue
        buf.append(line)
    flush()
    return sections


def fetch_document(symbol: str, accession: str, primary_document: str, form: str) -> dict:
    cik, _ = lookup(symbol)
    url = _doc_url(cik, accession, primary_document)
    sections = split_sections(html_to_lines(_get(url).content), "Cover")
    exhibits = []
    if form.startswith("8-K"):
        # 8-K 正文往往只有一句“见附件 99.1”，实际内容（如财报新闻稿）在 EX-99 附件里。
        # 附件是尽力而为：实测部分公告（如 PG、AMD 的一些 8-K）正文能下载，但目录 index.json 返回 404，
        # 这时只用正文，不让整篇公告失败
        try:
            index = _get(_doc_url(cik, accession, "index.json")).json()
        except SecError as e:
            if e.status != 404:
                raise
            log.warning("no index.json for %s %s, exhibits skipped", symbol, accession)
            index = {}
        names = [it["name"] for it in index.get("directory", {}).get("item", [])
                 if re.search(r"ex[-_]?99", it["name"], re.I) and it["name"].lower().endswith((".htm", ".html"))]
        for name in sorted(names)[:MAX_EXHIBITS]:
            lines = html_to_lines(_get(_doc_url(cik, accession, name)).content)
            if lines:
                sections.append({"name": "Exhibit " + name, "text": "\n".join(lines)})
                exhibits.append(name)
    return {
        "symbol": symbol.upper(),
        "accessionNo": accession,
        "url": url,
        "exhibits": exhibits,
        "charCount": sum(len(s["text"]) for s in sections),
        "sections": sections,
    }
