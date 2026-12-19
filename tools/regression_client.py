#!/usr/bin/env python3
"""Repeatable NeoForge 1.21.1 mcbridge remaster regression runner.

The runner prepares a creative superflat world, starts the dev client against that
world, exercises the local HTTP bridge, chat history, chat reply and retained game
actions, captures full screenshots plus right-half crops, and writes a JSON/Markdown
report. The remaster has no embedded browser, MCEF panel, HUD screen or `/ai` command.

Usage:
    python3 tools/regression_client.py [--keep-client]

Environment:
    MC_QUICKPLAY_WORLD   Existing singleplayer world name opened by quick play.
                         Defaults to RegressionFlat.
    MC_REGRESSION_TIMEOUT Seconds to wait for the client/world to become ready.
"""

from __future__ import annotations

import base64
import datetime as _dt
import json
import os
import re
import shutil
import signal
import socket
import struct
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

try:
    from PIL import Image
except ImportError as exc:
    raise SystemExit("Pillow is required: python3 -m pip install Pillow") from exc

try:
    import nbtlib
except ImportError as exc:
    raise SystemExit("nbtlib is required: python3 -m pip install nbtlib") from exc

REPO = Path(__file__).resolve().parents[1]
RUN = REPO / "run"
ART_ROOT = REPO / "tools" / "regression-artifacts"
WORLD = os.environ.get("MC_QUICKPLAY_WORLD", "RegressionFlat")
PORT = 25580
BASE = f"http://127.0.0.1:{PORT}"
READY_TIMEOUT = int(os.environ.get("MC_REGRESSION_TIMEOUT", "240"))
JAVA_HOME = "/home/user/jvm/jdk-21.0.13.1+2"

ART = ART_ROOT / _dt.datetime.now().strftime("%Y%m%d-%H%M%S")
RECORDS: list[dict[str, Any]] = []
SCREENSHOTS: list[dict[str, Any]] = []


def log(message: str) -> None:
    print(f"[regression] {message}", flush=True)


def base_env() -> dict[str, str]:
    env = os.environ.copy()
    env["JAVA_HOME"] = JAVA_HOME
    env["PATH"] = f"{JAVA_HOME}/bin:{env.get('PATH', '')}"
    env["DISPLAY"] = ":99.0"
    env["LIBGL_ALWAYS_SOFTWARE"] = "1"
    env["MC_QUICKPLAY_WORLD"] = WORLD
    return env


def http_request(method: str, path: str, body: dict[str, Any] | None = None, timeout: int = 10) -> dict[str, Any]:
    data = None
    headers = {"Accept": "application/json"}
    if body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json"
    request = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            raw = response.read()
            content_type = response.headers.get("Content-Type", "")
            if content_type.startswith("image/"):
                return {"status": response.status, "content_type": content_type, "bytes": raw}
            try:
                return {"status": response.status, "json": json.loads(raw.decode("utf-8"))}
            except (UnicodeDecodeError, json.JSONDecodeError):
                return {"status": response.status, "text": raw.decode("utf-8", errors="replace")}
    except urllib.error.HTTPError as exc:
        raw = exc.read().decode("utf-8", errors="replace")
        return {"status": exc.code, "error": raw}
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return {"status": None, "error": f"{type(exc).__name__}: {exc}"}


def record(step: str, result: dict[str, Any]) -> None:
    RECORDS.append({"step": step, "time": _dt.datetime.now().isoformat(timespec="seconds"), **result})
    log(f"{step}: HTTP {result.get('status')}")


def run_command(step: str, command: str, wait: float = 1.5) -> dict[str, Any]:
    result = http_request("POST", "/action", {"action": "command", "args": {"command": command}})
    record(step, result)
    time.sleep(wait)
    return result


def run_action(step: str, action: str, args: dict[str, Any] | None = None, wait: float = 1.0) -> dict[str, Any]:
    result = http_request("POST", "/action", {"action": action, "args": args or {}})
    record(step, result)
    time.sleep(wait)
    return result


def run_chat_config(step: str, body: dict[str, Any], wait: float = 1.0) -> dict[str, Any]:
    result = http_request("POST", "/chat/config", body)
    record(step, result)
    time.sleep(wait)
    return result


def run_chat_reply(step: str, body: dict[str, Any], wait: float = 1.0) -> dict[str, Any]:
    result = http_request("POST", "/chat/reply", body)
    record(step, result)
    time.sleep(wait)
    return result


def fetch_chat_messages(step: str, since: int = 0, limit: int = 50, wait: float = 0.8) -> dict[str, Any]:
    result = http_request("GET", f"/chat/messages?since={since}&limit={limit}")
    record(step, result)
    time.sleep(wait)
    return result


def fetch_chat_pending(step: str, wait: float = 0.8) -> dict[str, Any]:
    result = http_request("GET", "/chat/pending")
    record(step, result)
    time.sleep(wait)
    return result


def fetch_ui_state(step: str, wait: float = 1.0) -> dict[str, Any]:
    result = http_request("GET", "/ui/state")
    record(step, result)
    time.sleep(wait)
    return result


def flush_chat_pending(step: str, reason: str = "script", wait: float = 0.8) -> dict[str, Any]:
    result = http_request("POST", "/chat/flush", {"reason": reason})
    record(step, result)
    time.sleep(wait)
    return result


def analyze_image(image: Image.Image) -> dict[str, Any]:
    pixels = list(image.getdata())
    if not pixels:
        return {"unique_colors": 0, "mean_rgb": [0, 0, 0], "dark_ratio": 0.0}
    means = [round(sum(p[i] for p in pixels) / len(pixels), 2) for i in range(3)]
    dark = sum(max(p) < 40 for p in pixels) / len(pixels)
    return {
        "unique_colors": len(set(pixels)),
        "mean_rgb": means,
        "dark_ratio": round(dark, 3),
    }


def fetch_frame(step: str, wait: float = 0.8) -> dict[str, Any]:
    result = http_request("GET", "/frame?scale=0.5&quality=0.7&format=jpeg", timeout=20)
    record(step, {
        "status": result.get("status"),
        "content_type": result.get("content_type"),
        "bytes": len(result.get("bytes", b"")),
        "error": result.get("error"),
    })
    time.sleep(wait)
    return result


_WS_PORT: int | None = None


def ws_port() -> int:
    """Discover the WebSocket port exposed by /health (falls back to HTTP port + 1)."""
    global _WS_PORT
    if _WS_PORT is not None:
        return _WS_PORT
    try:
        health = http_request("GET", "/health", timeout=5).get("json") or {}
        port = health.get("wsPort")
        if isinstance(port, (int, float)) and port > 0:
            _WS_PORT = int(port)
            return _WS_PORT
    except Exception:
        pass
    _WS_PORT = PORT + 1
    return _WS_PORT


def frame_color_check(step: str) -> dict[str, Any]:
    """Checks that /frame PNG keeps the sky blue (channel order must not be swapped)."""
    import io
    result = http_request("GET", "/frame?scale=1.0&quality=0.9&format=png", timeout=20)
    if result.get("status") != 200:
        record(step, {"status": result.get("status") or 500, "error": result.get("error")})
        return {"ok": False}
    try:
        img = Image.open(io.BytesIO(result["bytes"])).convert("RGB")
        ART.mkdir(parents=True, exist_ok=True)
        (ART / "frame-color.png").write_bytes(result["bytes"])
        w, h = img.size
        pix = img.load()
        rs = gs = bs = n = 0
        for y in range(0, max(1, h // 5), 4):
            for x in range(w // 4, (3 * w) // 4, 8):
                r, g, b = pix[x, y]
                rs += r
                gs += g
                bs += b
                n += 1
        avg = [round(rs / n, 1), round(gs / n, 1), round(bs / n, 1)]
        # Sky must be blue-dominant; swapped R/B would make red dominate instead.
        ok = avg[2] > avg[0] + 3 and avg[2] >= avg[1]
        record(step, {
            "status": 200 if ok else 500,
            "size": [w, h],
            "top_avg_rgb": avg,
            "blue_dominant": ok,
        })
        return {"ok": ok, "avg": avg}
    except Exception as exc:
        record(step, {"status": 500, "error": f"{type(exc).__name__}: {exc}"})
        return {"ok": False}


def probe_ws(step: str) -> dict[str, Any]:
    """Verify the WebSocket handshake upgrades and authenticates; do not stream frames."""
    import http.client
    port = ws_port()
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
    try:
        conn.request("GET", "/ws", headers={
            "Connection": "Upgrade",
            "Upgrade": "websocket",
            "Sec-WebSocket-Key": "dGhlIHNhbXBsZSBub25jZQ==",
            "Sec-WebSocket-Version": "13",
        })
        resp = conn.getresponse()
        body = resp.read(64)
        record(step, {
            "status": resp.status,
            "port": port,
            "upgrade": resp.getheader("Upgrade"),
            "accepted": resp.getheader("Sec-WebSocket-Accept") is not None,
            "bytes": len(body),
        })
        return {"status": resp.status}
    except (OSError, TimeoutError) as exc:
        record(step, {"status": None, "error": f"{type(exc).__name__}: {exc}"})
        return {"status": None}
    finally:
        conn.close()


class _WsClient:
    """Tiny masked-client WebSocket helper for regression checks (RFC 6455 subset)."""

    def __init__(self, sock: socket.socket, initial: bytes = b"") -> None:
        self.sock = sock
        self.buf = bytearray(initial)

    def _read(self, n: int, timeout: float) -> bytes:
        self.sock.settimeout(timeout)
        while len(self.buf) < n:
            chunk = self.sock.recv(65536)
            if not chunk:
                raise ConnectionError("ws closed")
            self.buf.extend(chunk)
        out = bytes(self.buf[:n])
        del self.buf[:n]
        return out

    def send_json(self, obj: dict[str, Any]) -> None:
        payload = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        mask = os.urandom(4)
        n = len(payload)
        header = bytearray([0x81])
        if n < 126:
            header.append(0x80 | n)
        elif n <= 0xFFFF:
            header.append(0x80 | 126)
            header += struct.pack(">H", n)
        else:
            header.append(0x80 | 127)
            header += struct.pack(">Q", n)
        header += mask
        masked = bytes(b ^ mask[i % 4] for i, b in enumerate(payload))
        self.sock.sendall(bytes(header) + masked)

    def read_json(self, timeout: float) -> dict[str, Any]:
        while True:
            hdr = self._read(2, timeout)
            opcode = hdr[0] & 0x0F
            b1 = hdr[1]
            masked = bool(b1 & 0x80)
            ln = b1 & 0x7F
            if ln == 126:
                ln = struct.unpack(">H", self._read(2, timeout))[0]
            elif ln == 127:
                ln = struct.unpack(">Q", self._read(8, timeout))[0]
            mask = self._read(4, timeout) if masked else None
            data = self._read(ln, timeout)
            if mask:
                data = bytes(b ^ mask[i % 4] for i, b in enumerate(data))
            if opcode == 1:
                return json.loads(data.decode("utf-8"))
            if opcode == 8:
                raise ConnectionError("ws close frame")
            # opcode 9/10 (ping/pong) and other control frames are ignored.

    def close(self) -> None:
        try:
            self.sock.close()
        except OSError:
            pass


def _ws_open() -> _WsClient:
    port = ws_port()
    sock = socket.create_connection(("127.0.0.1", port), timeout=5)
    key = base64.b64encode(os.urandom(16)).decode("ascii")
    req = (
        f"GET /ws HTTP/1.1\r\n"
        f"Host: 127.0.0.1:{port}\r\n"
        f"Upgrade: websocket\r\n"
        f"Connection: Upgrade\r\n"
        f"Sec-WebSocket-Key: {key}\r\n"
        f"Sec-WebSocket-Version: 13\r\n\r\n"
    )
    sock.sendall(req.encode("ascii"))
    buf = b""
    while b"\r\n\r\n" not in buf:
        chunk = sock.recv(4096)
        if not chunk:
            raise ConnectionError("ws handshake closed")
        buf += chunk
    head, _, rest = buf.partition(b"\r\n\r\n")
    status_line = head.split(b"\r\n", 1)[0]
    if b" 101 " not in status_line:
        raise ConnectionError("ws handshake failed: " + status_line.decode("utf-8", "replace"))
    return _WsClient(sock, rest)


def _ws_wait_for(client: _WsClient, predicate: Any, deadline_seconds: float) -> dict[str, Any] | None:
    deadline = time.time() + deadline_seconds
    while time.time() < deadline:
        try:
            msg = client.read_json(max(0.05, deadline - time.time()))
        except (TimeoutError, socket.timeout):
            continue
        if predicate(msg):
            return msg
    return None


def ws_session_check(step: str) -> dict[str, Any]:
    """Full-duplex WS check: initial snapshots, RPC, chat push, frame subscribe/unsubscribe."""
    summary: dict[str, Any] = {}
    client: _WsClient | None = None
    try:
        client = _ws_open()
        initial_types: list[str] = []
        deadline = time.time() + 3.0
        while time.time() < deadline and not {"chat", "connection"}.issubset(set(initial_types)):
            try:
                msg = client.read_json(max(0.05, deadline - time.time()))
            except (TimeoutError, socket.timeout):
                continue
            if msg.get("type"):
                initial_types.append(str(msg["type"]))
        summary["initial_types"] = initial_types

        client.send_json({"type": "request", "id": 1, "action": "refresh"})
        resp = _ws_wait_for(
            client,
            lambda m: m.get("type") == "response" and m.get("id") == 1,
            3.0,
        )
        data = (resp or {}).get("data") or {}
        chat = data.get("chat") or {}
        summary["refresh_ok"] = bool(resp and resp.get("ok"))
        summary["refresh_has_connection"] = isinstance(data.get("connection"), dict)
        summary["refresh_has_chat"] = isinstance(chat, dict) and isinstance(chat.get("messages"), list)

        run_action("ws-chat-trigger", "chat", {"message": "ws push check"}, wait=0.5)
        pushed = _ws_wait_for(
            client,
            lambda m: m.get("type") == "chat" and any(
                "ws push check" in str(item.get("message", "")) for item in (m.get("messages") or [])
            ),
            4.0,
        )
        summary["chat_push_received"] = pushed is not None

        client.send_json({"action": "subscribe", "args": {"frames": True}})
        frame_msg = _ws_wait_for(client, lambda m: m.get("type") == "frame", 4.0)
        summary["frame_push_received"] = bool(
            frame_msg and frame_msg.get("mime") == "image/jpeg" and len(str(frame_msg.get("data", ""))) > 100
        )
        summary["frame_base64_chars"] = len(str((frame_msg or {}).get("data", "")))

        client.send_json({"action": "subscribe", "args": {"frames": False}})
        drain_until = time.time() + 0.8
        while time.time() < drain_until:
            try:
                client.read_json(0.2)
            except (TimeoutError, socket.timeout):
                pass
        stray_frames = 0
        observe_until = time.time() + 1.5
        while time.time() < observe_until:
            try:
                msg = client.read_json(0.3)
            except (TimeoutError, socket.timeout):
                continue
            if msg.get("type") == "frame":
                stray_frames += 1
        summary["frames_after_unsubscribe"] = stray_frames

        checks = [
            summary.get("refresh_ok"),
            summary.get("refresh_has_connection"),
            summary.get("refresh_has_chat"),
            summary.get("chat_push_received"),
            summary.get("frame_push_received"),
            stray_frames == 0,
            "chat" in initial_types,
            "connection" in initial_types,
        ]
        summary["ok"] = all(bool(x) for x in checks)
        record(step, {"status": 200 if summary["ok"] else 500, **summary})
        return summary
    except (OSError, TimeoutError, socket.timeout, ConnectionError, ValueError, json.JSONDecodeError) as exc:
        summary["error"] = f"{type(exc).__name__}: {exc}"
        summary["ok"] = False
        record(step, {"status": 500, **summary})
        return summary
    finally:
        if client is not None:
            client.close()
            time.sleep(0.2)


def capture(name: str) -> dict[str, Any]:
    result = http_request("GET", "/screenshot", timeout=20)
    if "bytes" not in result:
        record(f"screenshot:{name}", result)
        return {"name": name, "error": result.get("error") or result.get("status")}

    ART.mkdir(parents=True, exist_ok=True)
    image = Image.open(__import__("io").BytesIO(result["bytes"])).convert("RGB")
    width, height = image.size
    half = width // 2
    right = image.crop((half, 0, width, height))

    image_path = ART / f"{name}.png"
    right_path = ART / f"{name}-right.png"
    image_path.write_bytes(result["bytes"])
    right.save(right_path)

    analysis = {"full": analyze_image(image), "right": analyze_image(right)}
    brightness = sum(analysis["right"]["mean_rgb"]) / 3
    analysis["right"]["nonblank_heuristic"] = bool(
        analysis["right"]["unique_colors"] > 20 and brightness > 18
    )
    entry = {
        "name": name,
        "full_path": str(image_path.relative_to(REPO)),
        "right_path": str(right_path.relative_to(REPO)),
        "size": [width, height],
        **analysis,
    }
    SCREENSHOTS.append(entry)
    record(f"screenshot:{name}", {"status": 200, "saved": entry["right"]})
    return entry


def _template_save() -> Path:
    saves = RUN / "saves"
    candidates = [saves / "New World", saves / "MockTest"]
    for candidate in candidates:
        if (candidate / "level.dat").exists():
            return candidate
    if saves.exists():
        others = [
            child for child in saves.iterdir()
            if child.is_dir() and (child / "level.dat").exists()
        ]
        if others:
            return others[0]
    raise RuntimeError("No existing save template was found to clone for the RegressionFlat world.")


def _flat_overworld_generator() -> nbtlib.Compound:
    layers = nbtlib.List([
        nbtlib.Compound({"block": nbtlib.String("minecraft:bedrock"), "height": nbtlib.Int(1)}),
        nbtlib.Compound({"block": nbtlib.String("minecraft:dirt"), "height": nbtlib.Int(2)}),
        nbtlib.Compound({"block": nbtlib.String("minecraft:grass_block"), "height": nbtlib.Int(1)}),
    ])
    structure_overrides = nbtlib.List([
        nbtlib.String("minecraft:strongholds"),
        nbtlib.String("minecraft:villages"),
    ])
    settings = nbtlib.Compound({
        "biome": nbtlib.String("minecraft:plains"),
        "features": nbtlib.Byte(0),
        "lakes": nbtlib.Byte(0),
        "layers": layers,
        "structure_overrides": structure_overrides,
    })
    return nbtlib.Compound({"type": nbtlib.String("minecraft:flat"), "settings": settings})


def prepare_world() -> None:
    save_dir = RUN / "saves" / WORLD
    if save_dir.exists():
        shutil.rmtree(save_dir)

    template = _template_save()
    save_dir.mkdir(parents=True, exist_ok=True)
    shutil.rmtree(save_dir)
    shutil.copytree(template, save_dir)

    for stale in (
        "region", "poi", "playerdata", "entities", "session.lock",
        "level.dat_old", "advancements", "stats", "data", "datapacks",
        "DIM1", "DIM-1", "icon.png", "mods/mcef-cache",
    ):
        stale_path = save_dir / stale
        if stale_path.is_dir():
            shutil.rmtree(stale_path)
        elif stale_path.exists():
            stale_path.unlink()

    level = nbtlib.load(save_dir / "level.dat")
    data = level["Data"]
    data["GameType"] = nbtlib.Int(1)
    data["Difficulty"] = nbtlib.Byte(0)
    data["hardcore"] = nbtlib.Byte(0)
    data["allowCommands"] = nbtlib.Byte(1)
    data["LevelName"] = nbtlib.String(WORLD)
    data["initialized"] = nbtlib.Byte(1)
    data["WasModded"] = nbtlib.Byte(1)
    data.pop("Player", None)
    data["SpawnX"] = nbtlib.Int(0)
    data["SpawnY"] = nbtlib.Int(5)
    data["SpawnZ"] = nbtlib.Int(0)
    data["SpawnAngle"] = nbtlib.Float(0.0)

    world_gen = data["WorldGenSettings"]
    world_gen["seed"] = nbtlib.Long(0)
    world_gen["generate_features"] = nbtlib.Byte(0)
    world_gen["bonus_chest"] = nbtlib.Byte(0)

    dimensions = world_gen["dimensions"]
    overworld = dimensions["minecraft:overworld"]
    overworld["type"] = nbtlib.String("minecraft:overworld")
    overworld["generator"] = _flat_overworld_generator()

    level.save(save_dir / "level.dat")
    log(f"Prepared creative superflat world: {save_dir}")



def wait_for_client(client: subprocess.Popen[Any]) -> dict[str, Any]:
    log("Waiting for mcbridge bridge and client world...")
    deadline = time.time() + READY_TIMEOUT
    last_state: dict[str, Any] = {}
    while time.time() < deadline:
        if client.poll() is not None:
            raise RuntimeError(f"Client exited early with code {client.returncode}")
        health = http_request("GET", "/health", timeout=3)
        state = http_request("GET", "/state", timeout=3)
        last_state = state
        state_json = state.get("json") if isinstance(state.get("json"), dict) else {}
        if health.get("status") == 200 and state_json.get("level"):
            log("Bridge and world are ready.")
            return state
        time.sleep(2)
    raise TimeoutError(f"Client/world did not become ready within {READY_TIMEOUT}s; last state={last_state}")


def collect_log_issues() -> list[dict[str, str]]:
    issues: list[dict[str, str]] = []
    log_files = [RUN / "logs" / "latest.log", ART / "client.log"]
    patterns = re.compile(r"FATAL|ERROR|Exception|Caused by|NullPointerException|page load failed|console \[", re.I)
    benign = re.compile(
        r"OpenAL|SoundSystem|ALSA|alsa|dbus|bus\.cc|viz_main|gpu process|GPU process|ALSA lib|"
        r"cert_verify|ssl_client_socket|handshake failed|No matching issuer|ModDiscoverer|Skipping /home/user/gradle|"
        r"Pre render|Invalid standard cursor|65539|missing sound|GL ERROR",
        re.I,
    )
    seen: set[str] = set()
    for path in log_files:
        if not path.exists():
            continue
        for line in path.read_text(errors="replace").splitlines():
            if not patterns.search(line):
                continue
            line = line.strip()
            if line in seen:
                continue
            seen.add(line)
            severity = "non_fatal" if benign.search(line) else "fatal_or_error"
            issues.append({"source": str(path.relative_to(REPO)), "severity": severity, "line": line})
    return issues[:120]


def write_report(started: str, finished: str, client_code: int | None, issues: list[dict[str, str]]) -> None:
    ART.mkdir(parents=True, exist_ok=True)
    fatal_issues = [i for i in issues if i["severity"] == "fatal_or_error"]
    failed_http = [r for r in RECORDS if r.get("status") in (401, 403, 500)]
    report = {
        "started": started,
        "finished": finished,
        "world": WORLD,
        "bridge": BASE,
        "client_exit_code": client_code,
        "records": RECORDS,
        "screenshots": SCREENSHOTS,
        "log_issues": issues,
        "failed_http": failed_http,
        "pass": not fatal_issues and not failed_http and client_code in (0, 143),
    }
    (ART / "report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")

    lines = [
        f"# mcbridge 重制版回归报告 — {WORLD}",
        "",
        f"- 开始：{started}",
        f"- 结束：{finished}",
        f"- 桥接地址：`{BASE}`",
        f"- 客户端退出码：`{client_code}`",
        f"- 结论：{'通过' if report['pass'] else '存在问题，见日志/截图'}",
        "",
        "## 截图",
        "",
    ]
    for shot in SCREENSHOTS:
        lines.append(f"- `{shot['right_path']}` — size `{shot['size']}` — 右半非空启发式 `{shot.get('right', {}).get('nonblank_heuristic')}`")
    lines.extend(["", "## 日志问题", ""])
    if issues:
        for issue in issues:
            lines.append(f"- `{issue['severity']}` `{issue['source']}`: `{issue['line'][:220]}`")
    else:
        lines.append("- 未扫描到 FATAL/ERROR/Exception。")
    (ART / "report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    log(f"Report written: {ART / 'report.md'}")


def main() -> int:
    ART.mkdir(parents=True, exist_ok=True)
    started = _dt.datetime.now().isoformat(timespec="seconds")
    client: subprocess.Popen[Any] | None = None
    issues: list[dict[str, str]] = []
    client_code: int | None = None

    try:
        prepare_world()

        client_log = ART / "client.log"
        client = subprocess.Popen(
            ["./gradlew", "runClient"],
            cwd=REPO,
            env=base_env(),
            stdout=client_log.open("wb"),
            stderr=subprocess.STDOUT,
            start_new_session=True,
        )
        wait_for_client(client)
        time.sleep(5)

        record("bridge-health", http_request("GET", "/health"))
        record("bridge-info", http_request("GET", "/info"))
        connection = http_request("GET", "/bridge/connection")
        record("bridge-connection", connection)

        run_command("world-floor", "fill -8 0 -8 8 4 8 minecraft:stone", wait=1.0)
        run_command("world-teleport", "tp 0 5 0", wait=1.0)
        run_command("world-spawn", "setworldspawn 0 5 0", wait=1.0)
        run_command("world-gamerule", "gamerule fallDamage false", wait=1.0)
        time.sleep(2)
        capture("01-world-ready")

        fetch_frame("frame-ready")
        frame_color_check("frame-color")
        probe_ws("ws-upgrade")

        record("chat-config-default", http_request("GET", "/chat/config"))
        run_chat_config("chat-config-save", {
            "chatEnabled": True,
            "watchOtherPlayers": True,
            "ignoreSelf": False,
            "includeSystemMessages": True,
            "captureActionbar": True,
            "captureTitles": True,
            "captureToasts": False,
            "captureLocalChat": True,
            "replyPrefix": "[AI-TEST]",
            "replyStyle": "PREFIX",
            "filterMode": "ALL",
            "filteredPlayers": [],
            "maxHistory": 50,
            "chatBatchMode": "SINGLE",
            "chatBatchThreshold": 3,
            "chatBatchIncludeSystem": False,
            "chatBatchPendingLimit": 100,
        })
        run_command("chat-system-check", "list", wait=1.0)
        system_messages = fetch_chat_messages("chat-messages-after-system")
        ws_session_check("ws-session")

        run_command("ui-actionbar", 'title @s actionbar {"text":"REGRESSION_ACTIONBAR"}', wait=1.0)
        run_command("ui-title", 'title @s title {"text":"REGRESSION_TITLE"}', wait=1.0)
        run_command("ui-subtitle", 'title @s subtitle {"text":"REGRESSION_SUBTITLE"}', wait=1.0)
        ui_state = fetch_ui_state("ui-state-after-titles")
        ui_json = ui_state.get("json") if isinstance(ui_state.get("json"), dict) else {}
        record("ui-overlay-check", {
            "status": 200,
            "actionbar": ui_json.get("actionbar"),
            "title": ui_json.get("title"),
            "subtitle": ui_json.get("subtitle"),
            "local_chat_count": len(ui_json.get("localChat", [])),
            "toast_count": len(ui_json.get("toasts", []))
        })

        reply = run_chat_reply("chat-reply", {
            "message": "mcbridge remaster reply",
            "target": "RegressionPlayer",
            "prefix": "[AI-TEST]",
            "style": "PREFIX_AND_TARGET",
        })
        reply_messages = fetch_chat_messages("chat-messages-after-reply")
        record("chat-reply-format", {
            "status": 200,
            "message": (reply.get("json") or {}).get("message"),
            "history_count": len((reply_messages.get("json") or {}).get("messages", [])),
            "system_history_count": len((system_messages.get("json") or {}).get("messages", [])),
        })

        single_pending = fetch_chat_pending("chat-pending-single-default")
        run_chat_config("chat-config-buffered-threshold-2", {
            "chatBatchMode": "BUFFERED",
            "chatBatchThreshold": 2,
            "chatBatchIncludeSystem": False,
            "chatBatchPendingLimit": 100,
        })
        fetch_chat_pending("chat-pending-buffered-ready")
        run_action("batch-chat-one", "chat", {"message": "batch pending one"}, wait=1.0)
        pending_one = fetch_chat_pending("chat-pending-after-one")
        run_action("batch-chat-two", "chat", {"message": "batch pending two"}, wait=1.0)
        pending_two = fetch_chat_pending("chat-pending-after-threshold")
        threshold_messages = fetch_chat_messages("chat-messages-after-threshold-flush")
        threshold_batch = [
            item for item in (threshold_messages.get("json") or {}).get("messages", [])
            if item.get("batchId")
        ]
        record("chat-batch-threshold-check", {
            "status": 200,
            "single_pending_count": (single_pending.get("json") or {}).get("pendingCount"),
            "pending_after_one": (pending_one.get("json") or {}).get("pendingCount"),
            "pending_after_two": (pending_two.get("json") or {}).get("pendingCount"),
            "threshold_batch_count": len(threshold_batch),
            "threshold_batch_size": threshold_batch[-1].get("batchSize") if threshold_batch else None,
            "threshold_batch_reason": threshold_batch[-1].get("batchReason") if threshold_batch else None,
        })

        run_chat_config("chat-config-buffered-threshold-10", {
            "chatBatchMode": "BUFFERED",
            "chatBatchThreshold": 10,
        })
        run_action("batch-chat-manual", "chat", {"message": "batch manual flush"}, wait=1.0)
        pending_manual = fetch_chat_pending("chat-pending-before-manual-flush")
        manual_flush = flush_chat_pending("chat-flush-manual", "script")
        manual_messages = fetch_chat_messages("chat-messages-after-manual-flush")
        manual_batch = [
            item for item in (manual_messages.get("json") or {}).get("messages", [])
            if item.get("batchId")
        ]
        record("chat-batch-manual-check", {
            "status": 200,
            "pending_before_flush": (pending_manual.get("json") or {}).get("pendingCount"),
            "flushed_count": (manual_flush.get("json") or {}).get("messageCount"),
            "manual_batch_count": len(manual_batch),
            "manual_batch_size": manual_batch[-1].get("batchSize") if manual_batch else None,
            "manual_batch_reason": manual_batch[-1].get("batchReason") if manual_batch else None,
        })

        run_chat_config("chat-config-restore", {
            "ignoreSelf": True,
            "includeSystemMessages": False,
            "chatBatchMode": "SINGLE",
            "chatBatchThreshold": 3,
            "chatBatchIncludeSystem": False,
            "chatBatchPendingLimit": 100,
        })

        query_actions = [
            ("query-state", "state", {}),
            ("query-players", "players", {}),
            ("query-nearby-entities", "nearby_entities", {"radius": 16}),
            ("query-block-at", "block_at", {}),
        ]
        for step, action, args in query_actions:
            run_action(step, action, args, wait=0.8)

        action_tests = [
            ("action-look", "look", {"yaw": 180.0, "pitch": 90.0}),
            ("action-jump", "jump", {}),
            ("action-hotbar-slot", "hotbar_slot", {"slot": 0}),
            ("action-use", "use", {}),
            ("action-attack", "attack", {"radius": 8}),
            ("action-break-block", "break_block", {}),
            ("action-chat", "chat", {"message": "mcbridge regression check"}),
            ("action-vanilla-command", "command", {"command": "help"}),
        ]
        for step, action, args in action_tests:
            run_action(step, action, args, wait=0.8)

        capture("02-after-actions")
        record("pair-pending", http_request("GET", "/auth/pending"))
        run_command("pair-list", "mcbridge pair list", wait=1.0)

        issues = collect_log_issues()
        return 0
    except Exception as exc:
        issues = collect_log_issues()
        log(f"Regression failed: {type(exc).__name__}: {exc}")
        return 1
    finally:
        if client is not None and client.poll() is None:
            client.send_signal(signal.SIGTERM)
            try:
                client.wait(timeout=10)
            except subprocess.TimeoutExpired:
                client.send_signal(signal.SIGKILL)
        if client is not None:
            client_code = client.returncode
        finished = _dt.datetime.now().isoformat(timespec="seconds")
        write_report(started, finished, client_code, issues)


if __name__ == "__main__":
    sys.exit(main())
