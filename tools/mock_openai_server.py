#!/usr/bin/env python3
"""Local OpenAI-compatible mock provider for mcbridge agent smoke tests.

The first request returns one read-only `list_files` tool call. The next request,
which contains the tool result, returns a plain assistant final answer. Every
incoming request is appended to a JSONL log so the tool definitions and message
shape can be inspected after the run.
"""

import json
import sys
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

LOG_PATH = "/tmp/mcbridge-mock-requests.jsonl"
PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 25581
CALL_COUNTER = {"value": 0}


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
        tool_messages = [message for message in messages if message.get("role") == "tool"]
        tools = body.get("tools") or []

        CALL_COUNTER["value"] += 1
        record = {
            "call": CALL_COUNTER["value"],
            "time": time.time(),
            "has_tool_result": bool(tool_messages),
            "message_roles": [message.get("role") for message in messages],
            "tool_count": len(tools),
            "tools": tools,
            "body": body,
        }
        with open(LOG_PATH, "a", encoding="utf-8") as log_file:
            log_file.write(json.dumps(record, ensure_ascii=False) + "\n")

        if tool_messages:
            message = {
                "role": "assistant",
                "content": "Mock AI 已完成 list_files 工具调用。",
            }
            finish_reason = "stop"
            tool_calls = []
        else:
            tool_calls = [
                {
                    "id": "call_mock_1",
                    "type": "function",
                    "function": {
                        "name": "list_files",
                        "arguments": json.dumps({"path": "."}, ensure_ascii=False),
                    },
                }
            ]
            message = {"role": "assistant", "content": None, "tool_calls": tool_calls}
            finish_reason = "tool_calls"

        response = {
            "id": f"chatcmpl-mock-{CALL_COUNTER['value']}",
            "object": "chat.completion",
            "created": int(time.time()),
            "model": body.get("model", "mock-model"),
            "choices": [
                {"index": 0, "message": message, "finish_reason": finish_reason}
            ],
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
    server = HTTPServer(("127.0.0.1", PORT), MockHandler)
    print(f"Mock OpenAI provider listening on http://127.0.0.1:{PORT}", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
