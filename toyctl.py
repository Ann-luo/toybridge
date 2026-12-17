#!/usr/bin/env python3
"""本地调用 ToyBridge App 的 HTTP 接口（默认只在手机本机 127.0.0.1:8896 可用）。

环境变量 ELVA_BRIDGE_URL / ELVA_BRIDGE_TOKEN 可覆盖默认地址和本地 token。
"""
import json
import os
import sys
import urllib.request

BASE = os.environ.get("ELVA_BRIDGE_URL", "http://127.0.0.1:8896").rstrip("/")
TOKEN = os.environ.get("ELVA_BRIDGE_TOKEN", "dsh-toy-2026")


def call(path):
    sep = "&" if "?" in path else "?"
    url = f"{BASE}{path}{sep}token={TOKEN}"
    with urllib.request.urlopen(url, timeout=2) as r:
        return r.read().decode("utf-8")


def main():
    if len(sys.argv) < 2:
        print("用法: toyctl.py status | set <0-100> | mode <1-6> <1-5> | stop（6=智能模式）")
        return 2
    cmd = sys.argv[1]
    if cmd == "status":
        print(json.dumps(json.loads(call("/status")), ensure_ascii=False, indent=2))
    elif cmd == "set":
        level = int(sys.argv[2])
        print(call(f"/set?level={level}"))
    elif cmd == "mode":
        mode = int(sys.argv[2])
        level = int(sys.argv[3])
        print(call(f"/mode?mode={mode}&level={level}"))
    elif cmd == "stop":
        print(call("/stop"))
    else:
        print("未知命令")
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
