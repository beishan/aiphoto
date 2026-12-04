"""Resident llama.cpp server for local multimodal Gemma inference."""

import base64
import io
import json
import logging
import re
import socket
import subprocess
import time
from threading import Event, Thread
from urllib.error import HTTPError, URLError
from urllib.request import ProxyHandler, Request, build_opener

logger = logging.getLogger(__name__)
open_local = build_opener(ProxyHandler({})).open


class GemmaCaptionServer:
    def __init__(self, command: list[str], gpu: bool):
        with socket.socket() as listener:
            listener.bind(("127.0.0.1", 0))
            port = listener.getsockname()[1]
        self.url = f"http://127.0.0.1:{port}"
        self.process = None
        try:
            # llama.cpp writes initialization details, including the offloaded layer count.
            self.process = subprocess.Popen(
                [*command, "--host", "127.0.0.1", "--port", str(port), "--parallel", "1", "--no-webui"],
                stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
            )
            self._wait_until_ready(gpu)
        except BaseException:
            self.close()
            raise

    def _wait_until_ready(self, gpu: bool):
        full_offload = Event()
        diagnostic = ""

        def drain_logs():
            nonlocal diagnostic
            for raw_line in self.process.stderr:
                line = raw_line.decode("utf-8", errors="replace").strip()
                diagnostic = (diagnostic + "\n" + line)[-4000:]
                match = re.search(r"offloaded (\d+)/(\d+) layers to GPU", line)
                if match and match[1] == match[2] and match[1] != "0":
                    full_offload.set()
                    logger.info("Gemma: %s", line)

        self.log_thread = Thread(target=drain_logs, daemon=True)
        self.log_thread.start()
        deadline = time.monotonic() + 120
        while self.process.poll() is None and time.monotonic() < deadline:
            try:
                with open_local(self.url + "/health", timeout=2) as response:
                    if response.status == 200:
                        if gpu and not full_offload.wait(timeout=2):
                            raise RuntimeError("Gemma 未能将全部语言层加载到 GPU")
                        return
            except (URLError, TimeoutError):
                time.sleep(0.25)
        logger.error("Gemma server did not start: %s", diagnostic)
        raise RuntimeError("Gemma 启动失败，请检查模型文件、可用显存和 AI 服务日志")

    def describe(self, image, prompt: str, max_tokens: int) -> str:
        buffer = io.BytesIO()
        image.save(buffer, format="JPEG", quality=90)
        encoded = base64.b64encode(buffer.getvalue()).decode("ascii")
        payload = {
            "messages": [{"role": "user", "content": [
                {"type": "image_url", "image_url": {"url": "data:image/jpeg;base64," + encoded}},
                {"type": "text", "text": prompt},
            ]}],
            "max_tokens": max_tokens,
            "temperature": 0.1,
            "cache_prompt": False,
        }
        request = Request(
            self.url + "/v1/chat/completions",
            data=json.dumps(payload).encode("utf-8"),
            headers={"Content-Type": "application/json"},
        )
        try:
            with open_local(request, timeout=530) as response:
                return json.load(response)["choices"][0]["message"]["content"].strip()
        except HTTPError as exc:
            raise RuntimeError("Gemma 推理失败，请查看 AI 服务日志") from exc
        except (URLError, TimeoutError) as exc:
            self.close()
            raise RuntimeError("Gemma 推理进程不可用或超时") from exc

    def close(self):
        if self.process is None:
            return
        if self.process.poll() is None:
            self.process.terminate()
            try:
                self.process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait()
        if hasattr(self, "log_thread"):
            self.log_thread.join()
        self.process.stderr.close()
