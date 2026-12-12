#!/usr/bin/env python3
"""OpenAI-compatible mock provider for the mcbridge file/CMD tool chain.

Round 1 issues the nine registered file tools in dependency order, then run_cmd.
Round 2 returns a plain final assistant answer. Requests and tool results are
appended to JSONL so the Agent dispatch and result feedback can be inspected.
"""

import json
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

LOG_PATH = "/tmp/mcbridge-fs-cmd-chain-requests.jsonl"
PORT = 25582

ROUND_CALLS = [
    ("create_dir", {"path": "mock-chain/src"}),
    ("write_file", {"path": "mock-chain/src/demo.txt", "content": "original line"}),
    ("append_file", {"path": "mock-chain/src/demo.txt", "content": "\nappended line"}),
    ("edit_file", {"path": "mock-chain/src/demo.txt", "old": "original line", "new": "edited line"}),
    ("read_file", {"path": "mock-chain/src/demo.txt"}),
    ("search_files", {"name": "demo.txt", "content": "edited line", "limit": 10}),
    ("move_path", {"from": "mock-chain/src/demo.txt", "to": "mock-chain/demo-moved.txt"}),
    ("list_files", {"path": "mock-chain"}),
    ("delete_path", {"path": "mock-chain"}),
    ("run_cmd", {"command": "echo hello", "timeout_sec": 5}),
]

CALL_COUNTER = {"value": 0}


def calls_for(messages):
    tool_messages = [m for m in messages if m.get("role") == "tool"]
    return ROUND_CALLS if not tool_messages else []


class MockHandler(BaseHTTPRequestHandler):
    def do_POST(self):
        if self.path not in ("/chat/completions", "/v1/chat/completions"):
            self._send_json(404, {"ok": False, "error": f"Unknown path: {self.path}"})
            return

        length = int(self.headers.get("Content-Length", "0"))
        raw = self.rfile.read(length)
        try:
            body = json.loads(raw or b"{}")
        except json.JSONDecodeError:
            body = {"raw": raw.decode("utf-8", errors="replace")}

        messages = body.get("messages") or []
        tools = body.get("tools") or []
        expected = calls_for(messages)

        CALL_COUNTER["value"] += 1
        record = {
            "call": CALL_COUNTER["value"],
            "time": time.time(),
            "message_roles": [m.get("role") for m in messages],
            "tool_messages": [
                {"tool_call_id": m.get("tool_call_id"), "content": m.get("content")}
                for m in messages
                if m.get("role") == "tool"
            ],
            "tool_count": len(tools),
            "expected_calls": [{"name": n, "arguments": a} for n, a in expected],
            "tools": tools,
            "body": body,
        }
        with open(LOG_PATH, "a", encoding="utf-8") as log_file:
            log_file.write(json.dumps(record, ensure_ascii=False) + "\n")

        if expected:
            tool_calls = [
                {
                    "id": f"call_mock_fs_{CALL_COUNTER['value']}_{index}",
                    "type": "function",
                    "function": {
                        "name": name,
                        "arguments": json.dumps(args, ensure_ascii=False),
                    },
                }
                for index, (name, args) in enumerate(expected)
            ]
            message = {"role": "assistant", "content": None, "tool_calls": tool_calls}
            finish_reason = "tool_calls"
        else:
            message = {"role": "assistant", "content": "Mock AI 已完成文件与 CMD 工具链路检查。"}
            finish_reason = "stop"

        response = {
            "id": f"chatcmpl-mock-fs-cmd-{CALL_COUNTER['value']}",
            "object": "chat.completion",
            "created": int(time.time()),
            "model": body.get("model", "mock-fs-cmd-chain"),
            "choices": [{"index": 0, "message": message, "finish_reason": finish_reason}],
            "usage": {"prompt_tokens": 1, "completion_tokens": 1, "total_tokens": 2},
        }
        self._send_json(200, response)

    def log_message(self, *args):
        pass

    def _send_json(self, status, payload):
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


def main():
    open(LOG_PATH, "w", encoding="utf-8").close()
    server = HTTPServer(("127.0.0.1", PORT), MockHandler)
    print(f"Mock FS/CMD chain provider listening on http://127.0.0.1:{PORT}", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
