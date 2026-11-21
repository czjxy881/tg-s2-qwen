"""Validate a Qwen Token Plan key and provision it over the paired Android USB connection."""

import argparse
import base64
import json
import os
import re
import secrets
import subprocess
import threading
import time
import webbrowser
from html import escape
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs

from websockets.exceptions import InvalidStatus, WebSocketException
from websockets.sync.client import connect
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

PACKAGE = "local.tgs2.qwenvoice"
URI = "content://local.tgs2.qwenvoice.setup/credential"
ENDPOINT = (
    "wss://token-plan.maas.qianwenaiapi.com/api-ws/v1/realtime"
    "?model=qwen-audio-3.0-realtime-plus"
)


def local_form(port):
    route = "/qwen/" + secrets.token_urlsafe(24)
    accepted = []
    submission = threading.Lock()

    class Form(BaseHTTPRequestHandler):
        def setup(self):
            self.request.settimeout(10)
            super().setup()

        def log_message(self, format, *args):
            pass

        def reply(self, message, show_form=True):
            form = (f'<form method="post" action="{route}" autocomplete="off">'
                    '<label for="key">千问 Token Plan API Key</label><br>'
                    '<input id="key" name="key" type="password" autocomplete="off" '
                    'spellcheck="false" required autofocus style="width:100%;padding:12px;font-size:17px">'
                    '<p><button type="submit" style="padding:9px 24px;font-size:17px">验证并连接</button></p>'
                    '</form>') if show_form else ""
            page = ('<!doctype html><html lang="zh-CN"><meta charset="utf-8">'
                    '<meta name="viewport" content="width=device-width, initial-scale=1">'
                    '<title>千问语音授权</title><main style="max-width:480px;margin:12vh auto;padding:24px;'
                    'font:18px system-ui;line-height:1.6"><h1>千问语音授权</h1>'
                    f'<p>{escape(message)}</p>{form}</main></html>').encode()
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(page)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("Referrer-Policy", "no-referrer")
            self.send_header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'")
            try:
                self.end_headers()
                self.wfile.write(page)
            except (BrokenPipeError, ConnectionResetError):
                pass

        def is_authorized_route(self):
            return self.path == route and self.headers.get("Host") == f"127.0.0.1:{self.server.server_port}"

        def do_GET(self):
            if not self.is_authorized_route():
                self.send_error(404)
                return
            self.reply("粘贴 Token Plan 密钥并点击验证。个人版密钥以 sk-sp- 开头。")

        def do_POST(self):
            if not self.is_authorized_route() or self.headers.get("Sec-Fetch-Site") == "cross-site":
                self.send_error(403)
                return
            length = self.headers.get("Content-Length", "")
            if not length.isdigit() or not 1 <= int(length) <= 4096:
                self.send_error(400)
                return
            self.connection.settimeout(8)
            try:
                form = parse_qs(self.rfile.read(int(length)).decode(), max_num_fields=1)
            except ValueError:
                self.send_error(400)
                return
            key = form.get("key", [""])[0].strip()
            with submission:
                if accepted:
                    self.reply("Token Plan 已通过验证，正在配置音箱。", show_form=False)
                    return
                try:
                    validate(key)
                except ValueError as error:
                    print(str(error), flush=True)
                    self.reply(str(error))
                    return
                self.reply("Token Plan 已通过验证，正在配置音箱。", show_form=False)
                accepted.append(key)

    with ThreadingHTTPServer(("127.0.0.1", port), Form) as server:
        server.timeout = 1
        link = f"http://127.0.0.1:{server.server_port}{route}"
        print("本机授权页 " + link, flush=True)
        webbrowser.open(link)
        while not accepted:
            server.handle_request()
    return accepted[0]


def wait_for_event(socket, expected):
    deadline = time.monotonic() + 10
    while time.monotonic() < deadline:
        event = json.loads(socket.recv(timeout=max(0, deadline - time.monotonic())))
        if event.get("type") == expected:
            return
        if event.get("type") == "error":
            raise ValueError("千问拒绝了实时语音会话配置。")
    raise TimeoutError


def validate(key):
    if not re.fullmatch(r"sk-[A-Za-z0-9._-]{12,250}", key):
        raise ValueError("密钥格式无效。请粘贴千问 Token Plan 的 API Key。")
    config = {
        "modalities": ["audio", "text"],
        "voice": "longanqian",
        "instructions": "你是语音助手，回答简洁自然。",
        "input_audio_format": "pcm",
        "output_audio_format": "pcm",
        "turn_detection": {"type": "server_vad", "threshold": 0.5, "silence_duration_ms": 600},
    }
    try:
        with connect(
            ENDPOINT,
            additional_headers={"Authorization": "Bearer " + key},
            open_timeout=10,
            close_timeout=2,
        ) as socket:
            wait_for_event(socket, "session.created")
            socket.send(json.dumps({"type": "session.update", "session": config}))
            wait_for_event(socket, "session.updated")
    except InvalidStatus as failure:
        status = failure.response.status_code
        if status in (401, 403):
            raise ValueError(f"千问 Token Plan 返回 HTTP {status}。请核对密钥和套餐权限。") from None
        raise ValueError(f"千问 Token Plan 握手失败（HTTP {status}）。请稍后重试。") from None
    except (OSError, WebSocketException, json.JSONDecodeError):
        raise ValueError("未能连接千问实时语音。请检查电脑网络后重试。") from None


def provision(adb, key):
    payload = json.dumps({"key": key, "region": "token-plan"}, separators=(",", ":")).encode()
    deadline = time.monotonic() + 900
    while time.monotonic() < deadline:
        try:
            installed = subprocess.run(
                adb + ["shell", "pm", "path", PACKAGE], capture_output=True, timeout=8
            )
            if installed.stdout.startswith(b"package:"):
                break
        except subprocess.TimeoutExpired:
            pass
        time.sleep(3)
    else:
        raise SystemExit("等待语音应用安装超时。")
    provider = adb + ["shell", "content", "call", "--uri", URI, "--method"]
    response = subprocess.run(provider + ["prepare"], capture_output=True, timeout=20)
    encoded_public = re.search(rb"\bpublic_key=([A-Za-z0-9+/=]+)", response.stdout)
    if not encoded_public:
        raise SystemExit("音箱未能生成用于 USB 配置的公钥。")

    public_key = serialization.load_der_public_key(base64.b64decode(encoded_public[1]))
    aes_key = AESGCM.generate_key(bit_length=128)
    nonce = os.urandom(12)
    wrapped = public_key.encrypt(aes_key, padding.OAEP(
        mgf=padding.MGF1(hashes.SHA1()), algorithm=hashes.SHA256(), label=None
    ))
    ciphertext = AESGCM(aes_key).encrypt(nonce, payload, None)
    envelope = "v1." + base64.urlsafe_b64encode(wrapped + nonce + ciphertext).decode()
    written = subprocess.run(
        provider + ["configure", "--arg", envelope], capture_output=True, timeout=20
    )
    if not re.search(rb"\bconfigured=true\b", written.stdout):
        raise SystemExit("音箱未能保存 USB 配置。")
    print("音箱已加密保存千问 Token Plan 密钥。", flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", required=True, help="ADB device serial")
    parser.add_argument("--env", action="store_true", help="Use TOKEN_PLAN_API_KEY instead of the local form")
    parser.add_argument("--port", type=int, default=0, help="Loopback form port")
    args = parser.parse_args()
    if args.env:
        key = os.environ.get("TOKEN_PLAN_API_KEY", "").strip()
        try:
            validate(key)
        except ValueError as error:
            raise SystemExit(str(error)) from None
    else:
        key = local_form(args.port)
    print("千问实时语音已通过鉴权和会话配置，正在写入音箱。", flush=True)
    provision(["adb", "-s", args.serial], key)


if __name__ == "__main__":
    main()
