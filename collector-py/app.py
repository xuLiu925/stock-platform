"""美股日线采集小服务。

只负责"从上游取数据并转成统一格式"，不写数据库：入库、重试、调度都在 Java 端。
上游：yahoo（yfinance，带拆股/分红，主数据源）和 sina（AKShare 新浪接口，只有 K 线，备用）。

价格口径：统一返回【不复权的原始价格】。
- 新浪本来就是原始价格；
- Yahoo 的 OHLC（auto_adjust=False）已按拆股调整，这里用拆股记录换算回原始价格：
  原始价 = 调整价 × 该日之后所有拆股比例的乘积，原始成交量 = 调整成交量 ÷ 同一乘积。
这样不同数据源口径一致，以后再发生拆股，库里的历史数据也不用改。
"""
import logging
import os
import threading
import time
from datetime import date, timedelta

import akshare as ak
import pandas as pd
import yfinance as yf
from fastapi import FastAPI, HTTPException, Query
from pydantic import BaseModel

import sec

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
log = logging.getLogger("collector")

MIN_INTERVAL = float(os.getenv("COLLECTOR_MIN_INTERVAL_SECONDS", "1.0"))

app = FastAPI(title="stock-collector")


class Bar(BaseModel):
    date: date
    open: float
    high: float
    low: float
    close: float
    volume: int


class Action(BaseModel):
    date: date
    type: str  # SPLIT / DIVIDEND
    value: float  # 拆股比例（如 4.0 表示 1 拆 4）或每股分红（美元）


class History(BaseModel):
    symbol: str
    source: str
    bars: list[Bar]
    actions: list[Action]


class UpstreamError(Exception):
    def __init__(self, message: str, status: int = 502):
        super().__init__(message)
        self.status = status


class Throttle:
    """进程内的全局限流：任意两次上游请求之间至少间隔 MIN_INTERVAL 秒。"""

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


throttle = Throttle(MIN_INTERVAL)


def _is_rate_limited(e: Exception) -> bool:
    text = f"{type(e).__name__} {e}".lower()
    return "ratelimit" in text or "too many requests" in text or "429" in text


def _r(x: float) -> float:
    return round(float(x), 4)


def fetch_yahoo(symbol: str, start: date, end: date) -> History:
    yahoo_symbol = symbol.replace(".", "-")  # BRK.B -> BRK-B
    # 总是下载到今天：换算原始价格需要知道 end 之后发生的拆股
    today = date.today()
    throttle.wait()
    try:
        # yfinance 的 end 不包含当天，所以 +1 天
        df = yf.Ticker(yahoo_symbol).history(
            start=start.isoformat(),
            end=(max(end, today) + timedelta(days=1)).isoformat(),
            interval="1d",
            auto_adjust=False,
            actions=True,
            raise_errors=True,
        )
    except Exception as e:  # yfinance 抛出的异常类型随版本变化，统一包装
        if _is_rate_limited(e):
            raise UpstreamError(f"yahoo rate limited: {e}", 429)
        raise UpstreamError(f"yahoo error: {type(e).__name__}: {e}")

    rows, actions = [], []
    for ts, row in df.iterrows():
        d = ts.date()  # 索引是美东时区的时间戳，取日期即美东交易日
        split = row.get("Stock Splits", 0) or 0
        if split and split > 0:
            actions.append(Action(date=d, type="SPLIT", value=float(split)))
        div = row.get("Dividends", 0) or 0
        if div and div > 0 and d <= end:
            actions.append(Action(date=d, type="DIVIDEND", value=_r(div)))
        if not pd.isna(row["Close"]):
            rows.append((d, row))

    splits = [(a.date, a.value) for a in actions if a.type == "SPLIT"]
    bars = []
    for d, row in rows:
        if d > end:
            continue
        factor = 1.0
        for sd, ratio in splits:
            if sd > d:
                factor *= ratio
        bars.append(Bar(date=d, open=_r(row["Open"] * factor), high=_r(row["High"] * factor),
                        low=_r(row["Low"] * factor), close=_r(row["Close"] * factor),
                        volume=int(round(row["Volume"] / factor))))
    actions = [a for a in actions if a.date <= end]
    return History(symbol=symbol, source="yahoo", bars=bars, actions=actions)


def fetch_sina(symbol: str, start: date, end: date) -> History:
    # 新浪接口一次返回全部历史，按日期区间在本地过滤
    throttle.wait()
    try:
        df = ak.stock_us_hist_sina(symbol=symbol, adjust="")
    except Exception as e:
        if _is_rate_limited(e):
            raise UpstreamError(f"sina rate limited: {e}", 429)
        raise UpstreamError(f"sina error: {type(e).__name__}: {e}")
    if df is None or df.empty:
        raise UpstreamError(f"sina returned no data for {symbol}", 404)
    df["date"] = pd.to_datetime(df["date"]).dt.date
    df = df[(df["date"] >= start) & (df["date"] <= end)]
    bars = [
        Bar(date=r["date"], open=_r(r["open"]), high=_r(r["high"]), low=_r(r["low"]),
            close=_r(r["close"]), volume=int(r["volume"]))
        for _, r in df.iterrows() if not pd.isna(r["close"])
    ]
    return History(symbol=symbol, source="sina", bars=bars, actions=[])


SOURCES = {"yahoo": fetch_yahoo, "sina": fetch_sina}


@app.get("/health")
def health():
    return {"status": "ok", "yfinance": yf.__version__, "akshare": ak.__version__, "min_interval": MIN_INTERVAL,
            "sec_configured": sec.configured()}


@app.get("/v1/history", response_model=History)
def history(
    symbol: str = Query(..., pattern=r"^[A-Za-z][A-Za-z0-9.\-]{0,15}$"),
    start: date = Query(...),
    end: date = Query(...),
    source: str = Query("yahoo"),
):
    if source not in SOURCES:
        raise HTTPException(400, f"unknown source: {source}")
    if start > end:
        raise HTTPException(400, "start must be <= end")
    symbol = symbol.upper()
    t0 = time.monotonic()
    try:
        result = SOURCES[source](symbol, start, end)
    except UpstreamError as e:
        log.warning("fetch %s %s %s..%s failed: %s", source, symbol, start, end, e)
        raise HTTPException(e.status, str(e))
    log.info("fetch %s %s %s..%s -> %d bars, %d actions in %.2fs", source, symbol, start, end,
             len(result.bars), len(result.actions), time.monotonic() - t0)
    return result


# ---- SEC EDGAR 公告（第 4 阶段）----
SYMBOL_PATTERN = r"^[A-Za-z][A-Za-z0-9.\-]{0,15}$"
SEC_FORMS = {"10-K", "10-Q", "8-K", "10-K/A", "10-Q/A", "8-K/A"}


def _sec_call(fn, *args):
    try:
        return fn(*args)
    except sec.SecError as e:
        log.warning("sec %s%s failed: %s", fn.__name__, args, e)
        raise HTTPException(e.status, str(e))


@app.get("/v1/sec/filings")
def sec_filings(
    symbol: str = Query(..., pattern=SYMBOL_PATTERN),
    since: date = Query(...),
    forms: str = Query("10-K,10-Q,8-K"),
):
    wanted = {f.strip().upper() for f in forms.split(",") if f.strip()}
    if not wanted <= SEC_FORMS:
        raise HTTPException(400, f"unsupported forms: {sorted(wanted - SEC_FORMS)}")
    t0 = time.monotonic()
    result = _sec_call(sec.list_filings, symbol, wanted, since)
    log.info("sec filings %s since %s -> %d in %.2fs", symbol, since, len(result["filings"]), time.monotonic() - t0)
    return result


@app.get("/v1/sec/document")
def sec_document(
    symbol: str = Query(..., pattern=SYMBOL_PATTERN),
    accession: str = Query(..., pattern=r"^\d{10}-\d{2}-\d{6}$"),
    document: str = Query(..., pattern=r"^[A-Za-z0-9._\-]{1,120}$"),
    form: str = Query(...),
):
    t0 = time.monotonic()
    result = _sec_call(sec.fetch_document, symbol, accession, document, form.upper())
    log.info("sec document %s %s %s -> %d sections, %d chars in %.2fs", symbol, form, accession,
             len(result["sections"]), result["charCount"], time.monotonic() - t0)
    return result
