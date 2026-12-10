"""签发开发用的 JWT（HS256，只用标准库）。本项目没有用户系统，网关只负责校验 token。
用法：
    python scripts/dev_token.py --user 901              # 普通用户，有效期 12 小时
    python scripts/dev_token.py --user 1 --admin        # 带 scope=admin，可以调采集、公告运维接口
密钥读环境变量 GATEWAY_JWT_SECRET，没有则读 gateway/application-local.yml 的 gateway.auth.jwt-secret。
"""
import argparse
import base64
import hashlib
import hmac
import json
import os
import re
import time
from pathlib import Path


def b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def load_secret() -> str:
    secret = os.environ.get("GATEWAY_JWT_SECRET")
    if secret:
        return secret
    local = Path(__file__).resolve().parent.parent / "gateway" / "application-local.yml"
    m = re.search(r"jwt-secret:\s*\"?([^\"\s]+)\"?", local.read_text(encoding="utf-8")) if local.exists() else None
    if not m:
        raise SystemExit("找不到密钥：设置 GATEWAY_JWT_SECRET 或在 gateway/application-local.yml 配置 gateway.auth.jwt-secret")
    return m.group(1)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--user", type=int, required=True, help="用户 ID（正整数），写入 sub")
    ap.add_argument("--admin", action="store_true", help="加 scope=admin")
    ap.add_argument("--hours", type=float, default=12)
    args = ap.parse_args()
    now = int(time.time())
    payload = {"sub": str(args.user), "iat": now, "exp": now + int(args.hours * 3600), "iss": "stock-platform-dev"}
    if args.admin:
        payload["scope"] = "admin"
    header = {"alg": "HS256", "typ": "JWT"}
    signing_input = b64url(json.dumps(header, separators=(",", ":")).encode()) + "." + \
        b64url(json.dumps(payload, separators=(",", ":")).encode())
    sig = hmac.new(load_secret().encode(), signing_input.encode(), hashlib.sha256).digest()
    print(signing_input + "." + b64url(sig))


if __name__ == "__main__":
    main()
