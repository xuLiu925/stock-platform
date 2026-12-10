"""把 config/ 下的业务配置发布到 Nacos 配置中心（Group DEFAULT_GROUP），服务监听到变化后自动刷新。只用标准库。
用法（先开 SSH 隧道）：
    python scripts/nacos/publish_config.py                       # 发布全部，public 和 r730 两个命名空间都发
    python scripts/nacos/publish_config.py alert-service         # 只发布一个
    python scripts/nacos/publish_config.py --ns r730 alert-service   # 只发到 R730 容器用的命名空间
命名空间：本地开发的服务用 public，R730 上的容器用 r730（docker-compose.apps.yml 里的 NACOS_CONFIG_NAMESPACE）。
Nacos 密码读环境变量 NACOS_PASSWORD，没有则读 stock-app/application-local.yml（和 publish_rules.py 一样）。

注意：
- 文件以仓库为准，在控制台上改过的要同步回来，否则下次发布会覆盖掉；
- 发布前先在本地解析一遍 YAML 的基本格式（能装 PyYAML 就用它校验），格式坏了服务会解析失败、保持旧配置；
- 不要往这里放密钥：配置中心是明文。
"""
import json
import sys
from pathlib import Path

from publish_rules import password, post

HERE = Path(__file__).resolve().parent
GROUP = "DEFAULT_GROUP"
NAMESPACES = ["public", "r730"]


def check_yaml(name: str, content: str) -> None:
    try:
        import yaml  # noqa: 只有装了 PyYAML 才校验
    except ImportError:
        if "\t" in content:
            raise SystemExit(f"{name}: YAML 里不能有 Tab")
        return
    yaml.safe_load(content)


def main():
    args = sys.argv[1:]
    namespaces = NAMESPACES
    if args[:1] == ["--ns"]:
        namespaces, args = [args[1]], args[2:]
    names = args or [p.stem for p in sorted((HERE / "config").glob("*.yaml"))]
    token = json.loads(post("/nacos/v1/auth/login", {"username": "nacos", "password": password()}))["accessToken"]
    for name in names:
        content = (HERE / "config" / f"{name}.yaml").read_text(encoding="utf-8")
        check_yaml(name, content)
        for ns in namespaces:
            resp = post("/nacos/v3/admin/cs/config",
                        {"dataId": f"{name}.yaml", "groupName": GROUP, "namespaceId": ns,
                         "content": content, "type": "yaml"}, token)
            print(f"{ns}/{name}.yaml ->", resp)


if __name__ == "__main__":
    main()
