"""把 Sentinel 规则发布到 Nacos 配置中心（Group SENTINEL_GROUP），服务监听到变化立即生效。只用标准库。
用法（先开 SSH 隧道）：
    python scripts/nacos/publish_rules.py                      # 发布本目录下所有 *-rules.json
    python scripts/nacos/publish_rules.py gateway-flow-rules   # 只发布一个
Nacos 密码读环境变量 NACOS_PASSWORD，没有则读 stock-app/application-local.yml。

规则文件说明（JSON 不能写注释，写在这里）：
- gateway-flow-rules：网关限流，resource 是路由 ID。grade=1 按 QPS；intervalSec 统计窗口（秒）；
  paramItem.parseStrategy=2 + fieldName=X-Real-IP 表示按请求头 X-Real-IP（客户端真实 IP，由 Nginx 写入、网关补全）分别计数
  （filing-ask：每个 IP 每 60 秒 3 次）。不用 parseStrategy=0（对端地址）：前面有 Nginx 时对端都是 127.0.0.1。
- backtest-degrade-rules：回测调行情服务的熔断。grade=0 慢调用比例（count=最大 RT 毫秒，slowRatioThreshold=慢调用比例）；
  grade=1 异常比例（count=比例）。minRequestAmount 统计窗口内至少几个请求才判断，timeWindow 熔断时长（秒）。
"""
import json
import os
import re
import sys
import urllib.parse
import urllib.request
from pathlib import Path

NACOS = os.environ.get("NACOS_ADDR", "http://127.0.0.1:23848")
GROUP = "SENTINEL_GROUP"
HERE = Path(__file__).resolve().parent


def password() -> str:
    if os.environ.get("NACOS_PASSWORD"):
        return os.environ["NACOS_PASSWORD"]
    local = HERE.parent.parent / "stock-app" / "application-local.yml"
    m = re.search(r"nacos:\s*\n(?:\s+.*\n)*?\s+password:\s*\"?([^\"\n]+)\"?", local.read_text(encoding="utf-8"))
    if not m:
        raise SystemExit("找不到 Nacos 密码：设置 NACOS_PASSWORD")
    return m.group(1).strip()


def post(path: str, data: dict, token: str | None = None) -> str:
    headers = {"Content-Type": "application/x-www-form-urlencoded"}
    if token:
        headers["accessToken"] = token
    req = urllib.request.Request(NACOS + path, data=urllib.parse.urlencode(data).encode(), headers=headers)
    with urllib.request.urlopen(req, timeout=10) as r:
        return r.read().decode()


def main():
    token = json.loads(post("/nacos/v1/auth/login", {"username": "nacos", "password": password()}))["accessToken"]
    names = sys.argv[1:] or [p.stem for p in sorted(HERE.glob("*-rules.json"))]
    for name in names:
        content = (HERE / f"{name}.json").read_text(encoding="utf-8")
        json.loads(content)  # 先校验是合法 JSON，发布坏格式的规则会让服务端解析失败、规则被清空
        resp = post("/nacos/v3/admin/cs/config",
                    {"dataId": name, "groupName": GROUP, "content": content, "type": "json"}, token)
        print(name, "->", resp)


if __name__ == "__main__":
    main()
