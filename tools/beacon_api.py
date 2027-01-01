#!/usr/bin/env python3
# Beacon 本地控制接口命令行工具（通过 adb forward 连接 127.0.0.1:17890）
import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

PACKAGE = "cn.beacon.study"
PORT = 17890


def find_adb():
    adb = shutil.which("adb")
    if adb:
        return adb
    local = os.environ.get("LOCALAPPDATA", "")
    candidate = os.path.join(local, "Android", "Sdk", "platform-tools", "adb.exe")
    if os.path.exists(candidate):
        return candidate
    raise SystemExit("找不到 adb，请加入 PATH 或用 --adb 指定路径")


class Bridge:
    def __init__(self, serial=None, token=None, adb_path=None, local_port=PORT):
        self.adb = adb_path or find_adb()
        self.serial = serial or self.detect_device()
        self.local_port = local_port
        self._setup_forward()
        self.token = token or os.environ.get("BEACON_TOKEN") or self.read_token_from_device()

    def detect_device(self):
        out = self.run_adb("devices")
        for line in out.splitlines()[1:]:
            parts = line.split()
            if len(parts) == 2 and parts[1] == "device":
                return parts[0]
        raise SystemExit("没有在线的 adb 设备")

    def run_adb(self, *args):
        serial = getattr(self, "serial", None)
        cmd = [self.adb] + (["-s", serial] if serial else []) + list(args)
        proc = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
        return proc.stdout

    def _setup_forward(self):
        self.run_adb("forward", f"tcp:{self.local_port}", f"tcp:{PORT}")

    def read_token_from_device(self):
        raw = self.run_adb("shell", "run-as", PACKAGE, "cat", "shared_prefs/choices.xml")
        try:
            root = ET.fromstring(raw)
            for node in root:
                if node.attrib.get("name") == "api.token" and node.text:
                    return node.text.strip()
        except ET.ParseError:
            pass
        m = re.search(r'name="api\.token">([^<]+)<', raw)
        if m:
            return m.group(1)
        raise SystemExit("读取设备令牌失败（非 debug 包不支持 run-as），请到「设置 → 本地控制接口」复制令牌后用 --token 或 BEACON_TOKEN 传入，并确认接口已开启")

    def http(self, method, path, body=None, timeout=200):
        url = f"http://127.0.0.1:{self.local_port}{path}"
        data = None
        headers = {"Authorization": f"Bearer {self.token}"}
        if body is not None:
            data = json.dumps(body, ensure_ascii=False).encode("utf-8") if not isinstance(body, bytes) else body
            headers["Content-Type"] = "application/json; charset=utf-8"
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                raw = resp.read().decode("utf-8")
                return json.loads(raw) if raw else {}
        except urllib.error.HTTPError as e:
            raw = e.read().decode("utf-8", errors="replace")
            try:
                err = json.loads(raw)
            except json.JSONDecodeError:
                err = {"error": raw or str(e)}
            err["_httpStatus"] = e.code
            return err
        except urllib.error.URLError as e:
            raise SystemExit(f"连接本地接口失败：{e.reason}（请确认 App 在前台运行且已开启本地控制接口）")

    def mcp_call(self, tool, arguments=None):
        payload = {
            "jsonrpc": "2.0",
            "id": 1,
            "method": "tools/call",
            "params": {"name": tool, "arguments": arguments or {}},
        }
        res = self.http("POST", "/mcp", payload)
        result = res.get("result") or {}
        if result.get("isError") or "error" in res:
            content = result.get("content") or []
            print(content[0].get("text", "") if content else json.dumps(res, ensure_ascii=False, indent=2))
            sys.exit(1)
        if "structuredContent" in result:
            return result["structuredContent"]
        content = result.get("content") or []
        if content and content[0].get("type") == "text":
            text = content[0]["text"]
            try:
                return json.loads(text)
            except json.JSONDecodeError:
                return text
        return result


def load_json_arg(path):
    with open(path, "r", encoding="utf-8-sig") as f:
        return json.load(f)


def main():
    parser = argparse.ArgumentParser(description="Beacon 本地控制接口 CLI（adb forward + REST/MCP）")
    parser.add_argument("--serial", default=None, help="adb 设备序列号")
    parser.add_argument("--token", default=None, help="访问令牌（默认自动从 debug 包 run-as 读取）")
    parser.add_argument("--adb", default=None, help="adb 可执行文件路径")
    sub = parser.add_subparsers(dest="cmd", required=True)

    sub.add_parser("status", help="查看数据库规模与运行/审批状态")
    sub.add_parser("tools", help="通过 MCP 列出全部可用工具")

    p_mcp = sub.add_parser("mcp", help="调用任意 MCP 工具")
    p_mcp.add_argument("tool")
    p_mcp.add_argument("--args", default=None, help="工具参数 JSON 字符串")
    p_mcp.add_argument("--file", default=None, help="工具参数 JSON 文件路径")

    p_val = sub.add_parser("validate", help="校验招生项目 JSON 数组文件（不写库）")
    p_val.add_argument("file")

    p_imp = sub.add_parser("import", help="校验并原子导入招生项目 JSON 数组文件")
    p_imp.add_argument("file")
    p_imp.add_argument("--insert-only", action="store_true", help="只补缺不覆盖已有 ID")

    p_patch = sub.add_parser("patch", help="字段补丁预览或写库")
    p_patch.add_argument("program_id")
    p_patch.add_argument("fields", help="字段 JSON 字符串或文件路径")
    p_patch.add_argument("--commit", action="store_true")

    p_chat = sub.add_parser("chat", help="向 Beacon 发消息并等待回复或审批")
    p_chat.add_argument("text")
    p_chat.add_argument("--cid", default="", help="对话 ID（留空新建对话）")
    p_chat.add_argument("--wait", type=int, default=120, help="最长等待秒数，0 为立即返回")

    p_app = sub.add_parser("approve", help="处理当前待审批卡片")
    p_app.add_argument("--reject", action="store_true")
    p_app.add_argument("--json-file", default=None, help="修改后的 editable JSON 文件")

    args = parser.parse_args()
    bridge = Bridge(serial=args.serial, token=args.token, adb_path=args.adb)

    if args.cmd == "status":
        out = bridge.http("GET", "/api/status")
    elif args.cmd == "tools":
        res = bridge.http("POST", "/mcp", {"jsonrpc": "2.0", "id": 1, "method": "tools/list"})
        out = res.get("result", res)
    elif args.cmd == "mcp":
        params = {}
        if args.file:
            params = load_json_arg(args.file)
        elif args.args:
            params = json.loads(args.args)
        out = bridge.mcp_call(args.tool, params)
    elif args.cmd == "validate":
        out = bridge.http("POST", "/api/catalog/validate", load_json_arg(args.file))
        print(json.dumps(out, ensure_ascii=False, indent=2))
        sys.exit(0 if out.get("valid") else 1)
    elif args.cmd == "import":
        payload = load_json_arg(args.file)
        if isinstance(payload, list):
            payload = {"items": payload}
        elif isinstance(payload, dict) and "items" not in payload and "json" not in payload and "programs" in payload:
            payload = {"items": payload["programs"]}
        payload["insertOnly"] = args.insert_only
        out = bridge.http("POST", "/api/catalog/import", payload)
    elif args.cmd == "patch":
        fields = load_json_arg(args.fields) if os.path.exists(args.fields) else json.loads(args.fields)
        out = bridge.http("POST", "/api/catalog/patch", {"program_id": args.program_id, "fields": fields, "commit": args.commit})
    elif args.cmd == "chat":
        out = bridge.http("POST", "/api/chat/send", {"conversationId": args.cid, "text": args.text, "waitSeconds": args.wait}, timeout=max(200, args.wait + 30))
        print(json.dumps(out, ensure_ascii=False, indent=2))
        if out.get("awaitingApproval"):
            sys.exit(3)
        return
    elif args.cmd == "approve":
        body = {"approved": not args.reject}
        if args.json_file:
            with open(args.json_file, "r", encoding="utf-8-sig") as f:
                body["json"] = f.read()
        out = bridge.http("POST", "/api/chat/approval", body)
    else:
        return
    print(json.dumps(out, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
