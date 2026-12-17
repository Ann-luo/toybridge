#!/usr/bin/env python3
"""艾娃（SVAKOM Elva）本地 MCP 服务（stdio）。

把手机上的 ToyBridge App 本地 HTTP 接口（默认 127.0.0.1:8896）包成 MCP 工具，
供任何支持 MCP 的客户端调用。只依赖 Python 标准库。

环境变量（可选）：
  ELVA_BRIDGE_URL    默认 http://127.0.0.1:8896
  ELVA_BRIDGE_TOKEN  默认 dsh-toy-2026（需与 App 内常量一致）

工具：
  toy_status  查看连接/当前输出/上限/剩余时间
  toy_set     手动强度 0-100（0=停）
  toy_mode    模式 1-6（6=智能模式）+ 档位 1-5
  toy_stop    立即停止

安全由艾娃桥 App 兜底：上限、单次 10 分钟、30 秒无指令自动停、断开自动停。
本服务发指令前先确认 App 已连上 Elva，避免“假成功”。
"""
import json
import os
import sys
import urllib.parse
import urllib.request

BASE = os.environ.get("ELVA_BRIDGE_URL", "http://127.0.0.1:8896").rstrip("/")
TOKEN = os.environ.get("ELVA_BRIDGE_TOKEN", "dsh-toy-2026")
HTTP_TIMEOUT = 2.0

TOOLS = [
    {
        "name": "toy_status",
        "description": "查看艾娃当前状态：是否已连接 Elva、当前模式/档位或手动强度、强度上限、本轮剩余时间、空闲自动停倒计时。",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "toy_set",
        "description": "设置艾娃的手动振动强度（0-100，0=停止）。实际强度会被 App 里设的上限裁剪；30 秒没有新指令会自动停。只在用户明确说要用/叫你调时才调用，不得自己主动发起；使用前先看 toy_status；用户说停/不要/等一下立刻调 toy_stop。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "level": {"type": "integer", "minimum": 0, "maximum": 100,
                          "description": "强度百分比 0-100"},
            },
            "required": ["level"],
        },
    },
    {
        "name": "toy_mode",
        "description": "切换艾娃的模式：mode=1-5 是 5 种花样，mode=6 是智能模式（自动变化的节奏），level=1-5 是模式档位（受 App 上限裁剪）。30 秒没有新指令会自动停。只在用户明确说要用/叫你调时才调用，不得自己主动发起；用户说停/不要/等一下立刻调 toy_stop。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "mode": {"type": "integer", "minimum": 1, "maximum": 6,
                         "description": "1-5=花样，6=智能模式"},
                "level": {"type": "integer", "minimum": 1, "maximum": 5,
                          "description": "档位 1-5（约 30/45/65/80/100%，受 App 上限裁剪）"},
            },
            "required": ["mode", "level"],
        },
    },
    {
        "name": "toy_stop",
        "description": "立即停止艾娃的振动并清除当前模式/强度。用户说停、不要、等一下，或用户收回/不想继续时立刻调用，不需要再确认。",
        "inputSchema": {"type": "object", "properties": {}},
    },
]

MODE_NAMES = {1: "模式1", 2: "模式2", 3: "模式3", 4: "模式4", 5: "模式5", 6: "智能模式"}


class ToolError(Exception):
    pass


def _http(path, params=None):
    q = {"token": TOKEN}
    if params:
        q.update(params)
    url = f"{BASE}{path}?{urllib.parse.urlencode(q)}"
    try:
        with urllib.request.urlopen(url, timeout=HTTP_TIMEOUT) as resp:
            body = resp.read().decode("utf-8")
    except Exception as exc:  # URLError / HTTPError / timeout
        raise ToolError(f"连不上艾娃桥（{BASE}）：{exc}。确认手机上的「艾娃桥」在运行。")
    try:
        return json.loads(body)
    except Exception:
        raise ToolError(f"艾娃桥返回了无法解析的内容：{body[:200]}")


def status():
    data = _http("/status")
    if not isinstance(data, dict):
        raise ToolError("艾娃桥状态格式不对")
    return data


def require_connected():
    st = status()
    if not st.get("connected"):
        raise ToolError("艾娃桥现在没有连上 Elva。先在手机 App 里点「扫描设备」连接 Elva，再试。")
    return st


def summarize(st):
    if not st.get("connected"):
        base = "未连接 Elva（艾娃桥在运行，但蓝牙没连上）"
    else:
        base = "已连接 Elva"
    if base != "未连接 Elva（艾娃桥在运行，但蓝牙没连上）":
        mode = int(st.get("mode") or 0)
        plevel = int(st.get("patternLevel") or 0)
        level = int(st.get("level") or 0)
        if mode > 0:
            what = f"{MODE_NAMES.get(mode, '模式' + str(mode))}，档位 {plevel}/{st.get('maxPatternLevel', '?')}"
        elif level > 0:
            what = f"手动强度 {level}%"
        else:
            what = "当前没有输出（停止）"
        base += f"；上限 {st.get('max', 100)}%；{what}"
        if mode > 0 or level > 0:
            base += f"；本轮剩 {st.get('sessionLeftSec', 0)}s，空闲自动停 {st.get('idleLeftSec', 0)}s"
    return base


def redact(st):
    return {k: st.get(k) for k in (
        "connected", "level", "mode", "patternLevel", "max", "maxPatternLevel",
        "sessionLeftSec", "idleLeftSec")}


def format_state(st):
    return summarize(st) + "\n" + json.dumps(redact(st), ensure_ascii=False)


def tool_status(_args):
    st = status()
    return format_state(st), False


def tool_set(args):
    level = args.get("level")
    if not isinstance(level, int) or isinstance(level, bool) or not (0 <= level <= 100):
        raise ToolError("level 必须是 0-100 的整数")
    require_connected()
    _http("/set", {"level": level})
    st = status()
    if level == 0:
        prefix = "已停止。"
    else:
        actual = st.get("level", 0)
        if int(st.get("mode") or 0) > 0 or int(actual or 0) != level:
            prefix = (f"已请求 {level}%，但实际是 {actual}%"
                      f"（可能被 App 上限 {st.get('max', 100)}% 裁剪）。")
        else:
            prefix = f"已设置手动强度 {level}%。"
    return prefix + "\n" + format_state(st), False


def tool_mode(args):
    mode = args.get("mode")
    level = args.get("level")
    if not isinstance(mode, int) or isinstance(mode, bool) or not (1 <= mode <= 6):
        raise ToolError("mode 必须是 1-6（6=智能模式）")
    if not isinstance(level, int) or isinstance(level, bool) or not (1 <= level <= 5):
        raise ToolError("level 必须是 1-5 的档位")
    require_connected()
    _http("/mode", {"mode": mode, "level": level})
    st = status()
    actual_mode = int(st.get("mode") or 0)
    actual_level = int(st.get("patternLevel") or 0)
    if actual_mode != mode or actual_level != level:
        prefix = (f"已请求 {MODE_NAMES[mode]} 档位{level}，但实际是 "
                  f"{MODE_NAMES.get(actual_mode, '无模式')} 档位{actual_level}"
                  f"（可能上限太低或 App 拒绝）；"
                  f"上限 {st.get('max', 100)}%。")
    else:
        prefix = f"已设置 {MODE_NAMES[mode]} 档位 {level}。"
    return prefix + "\n" + format_state(st), False


def tool_stop(_args):
    st = status()
    if not st.get("connected"):
        # 仍然发停止，能停就停
        try:
            _http("/stop")
        except ToolError:
            pass
        return "艾娃桥未连接 Elva（已尝试停止）。\n" + format_state(st), False
    _http("/stop")
    st = status()
    return "已发送停止。\n" + format_state(st), False


HANDLERS = {
    "toy_status": tool_status,
    "toy_set": tool_set,
    "toy_mode": tool_mode,
    "toy_stop": tool_stop,
}


def dispatch(name, args):
    handler = HANDLERS.get(name)
    if handler is None:
        raise ToolError(f"未知工具：{name}")
    return handler(args if isinstance(args, dict) else {})


def send(obj):
    sys.stdout.write(json.dumps(obj, ensure_ascii=False) + "\n")
    sys.stdout.flush()


def serve():
    for raw in sys.stdin:
        raw = raw.strip()
        if not raw:
            continue
        try:
            msg = json.loads(raw)
        except Exception:
            continue
        method = msg.get("method")
        mid = msg.get("id")
        if mid is None:
            continue  # 通知，不需要回
        if method == "initialize":
            params = msg.get("params") or {}
            proto = params.get("protocolVersion") or "2024-11-05"
            send({"jsonrpc": "2.0", "id": mid, "result": {
                "protocolVersion": proto,
                "capabilities": {"tools": {}},
                "serverInfo": {"name": "elva-toy", "version": "1.0.0"},
            }})
        elif method == "ping":
            send({"jsonrpc": "2.0", "id": mid, "result": {}})
        elif method == "tools/list":
            send({"jsonrpc": "2.0", "id": mid, "result": {"tools": TOOLS}})
        elif method == "tools/call":
            params = msg.get("params") or {}
            name = params.get("name")
            args = params.get("arguments") or {}
            try:
                text, is_error = dispatch(name, args)
            except ToolError as exc:
                text, is_error = str(exc), True
            except Exception as exc:
                text, is_error = f"艾娃工具内部错误：{exc}", True
            send({"jsonrpc": "2.0", "id": mid, "result": {
                "content": [{"type": "text", "text": text}],
                "isError": bool(is_error),
            }})
        else:
            send({"jsonrpc": "2.0", "id": mid, "error": {
                "code": -32601, "message": f"Method not found: {method}"}})


def selftest():
    print(summarize(status()))
    print(json.dumps(redact(status()), ensure_ascii=False))


if __name__ == "__main__":
    if len(sys.argv) > 1 and sys.argv[1] == "--selftest":
        selftest()
    else:
        serve()
