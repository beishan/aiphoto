"""Detailed Chinese photo descriptions via a local Ollama instance."""

import base64
import http.client
import io
import json
from urllib.parse import urlsplit

from media import decode_media

MODEL = "qwen2.5vl:3b"
PROMPT = (
    "用中文详细描述这张照片。先交代场景和主要人物，再描述清楚可见的衣着款式、颜色、配饰，"
    "以及各人物的姿势、身体朝向、手部动作和与周围物体的关系。"
    "只写图中可见内容，省略模糊或被遮挡的细节，不推测身份、族裔或意图。"
    "没有人物时，描述主要物体、布局及可见细节。直接输出描述正文。"
)


def describe(base_url: str, data: bytes, filename: str) -> str:
    url = urlsplit(base_url)
    if url.scheme not in {"http", "https"} or not url.hostname or url.username or url.password:
        raise ValueError("QWEN_OLLAMA_URL 必须是本地 Ollama 的 HTTP(S) 地址")
    image = decode_media(data, filename)
    image.thumbnail((1024, 1024))
    buffer = io.BytesIO()
    image.save(buffer, format="JPEG", quality=90)
    body = {
        "model": MODEL,
        "messages": [{
            "role": "user", "content": PROMPT,
            "images": [base64.b64encode(buffer.getvalue()).decode("ascii")],
        }],
        "stream": False,
        "keep_alive": 0,
        "options": {"num_ctx": 2048, "num_predict": 384, "temperature": 0.1},
    }
    connection_type = http.client.HTTPSConnection if url.scheme == "https" else http.client.HTTPConnection
    connection = connection_type(url.hostname, url.port, timeout=240)
    try:
        connection.request("POST", url.path.rstrip("/") + "/api/chat", json.dumps(body).encode(),
                           {"Content-Type": "application/json"})
        response = connection.getresponse()
        result = json.loads(response.read())
        if response.status != 200:
            raise RuntimeError(result.get("error") or f"Ollama HTTP {response.status}")
        text = result.get("message", {}).get("content", "").strip()
        if not text:
            raise RuntimeError("Qwen 未返回详细描述")
        return text
    finally:
        connection.close()
