"""Detailed Chinese photo descriptions from a local GGUF model."""

import logging
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory

from PIL import Image

from media import decode_media

logger = logging.getLogger(__name__)
WEIGHTS = "Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf"
PROJECTOR = "mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf"
PROMPT = (
    "用中文详细描述这张照片。先交代场景和主要人物，再描述清楚可见的衣着款式、颜色、配饰，"
    "以及各人物的姿势、身体朝向、手部动作和与周围物体的关系。"
    "只写图中可见内容，省略模糊或被遮挡的细节，不推测身份、族裔或意图。"
    "没有人物时，描述主要物体、布局及可见细节。直接输出描述正文。"
)


class QwenCaptionModel:
    def __init__(self, path: str, device: str, variant: str = "qwen_caption"):
        use_gpu = device == "cuda"
        model_files = {
            "qwen_caption": (WEIGHTS, PROJECTOR),
            "qwen_abliterated": ("ggml-model-Q4_K_M.gguf", "mmproj-ggml-model-f16.gguf"),
            "gemma_caption": ("gemma-3-4b-it-null-space-abliterated-q4_k_m.gguf", "mmproj-gemma-3-4b-f16.gguf"),
        }
        weights, projector = model_files[variant]
        self.max_tokens = 2048 if variant == "gemma_caption" else 1024
        self.command = [
            "llama-mtmd-cuda" if use_gpu else "llama-mtmd-cpu",
            "-m", str(Path(path) / weights), "--mmproj", str(Path(path) / projector),
            "-ngl", "20" if use_gpu else "0", "--no-mmproj-offload",
            "-c", "6144" if variant == "gemma_caption" else "4096", "-b", "256", "-t", "4", "--temp", "0.1",
        ]
        self.server = None
        self.server_command = None
        self.use_gpu = use_gpu
        if variant == "gemma_caption":
            from models.gemma_caption import GemmaCaptionServer

            command = self.command.copy()
            command[0] = "llama-server-cuda" if use_gpu else "llama-server-cpu"
            command[command.index("-ngl") + 1] = "999" if use_gpu else "0"
            self.server_command = command
            self.server = GemmaCaptionServer(command, use_gpu)
        else:
            self._run(Image.new("RGB", (224, 224), "white"), 1)

    def close(self):
        if self.server is not None:
            self.server.close()

    def describe(self, data: bytes, filename: str, prompt: str | None = None) -> str:
        image = decode_media(data, filename)
        image.thumbnail((896, 896))
        if self.server_command is None:
            caption = self._run(image, self.max_tokens, prompt)
        else:
            if self.server.process.poll() is not None:
                from models.gemma_caption import GemmaCaptionServer

                self.server.close()
                self.server = GemmaCaptionServer(self.server_command, self.use_gpu)
            caption = self.server.describe(image, prompt or PROMPT, self.max_tokens)
        if not caption:
            raise RuntimeError("模型未返回详细描述")
        return caption

    def _run(self, image: Image.Image, max_tokens: int, prompt: str | None = None) -> str:
        with TemporaryDirectory(prefix="qwen-caption-") as directory:
            picture = Path(directory) / "photo.jpg"
            image.save(picture, format="JPEG", quality=90)
            try:
                result = subprocess.run(
                    [*self.command, "--image", str(picture), "-p", prompt or PROMPT, "-n", str(max_tokens)],
                    capture_output=True, timeout=600, check=False,
                )
            except subprocess.TimeoutExpired as exc:
                raise RuntimeError("Qwen 详细描述推理超时") from exc
        diagnostics = result.stderr.decode("utf-8", errors="replace")
        if result.returncode:
            logger.error("llama.cpp exited with code %s: %s", result.returncode, diagnostics[-4000:])
            lower = diagnostics.lower()
            if "out of memory" in lower or "cudaerroroutofmemory" in lower:
                raise RuntimeError("GPU 显存不足，请关闭其他模型或选择 CPU")
            if "no cuda-capable device" in lower or "cuda driver" in lower:
                raise RuntimeError("CUDA 设备不可用，请检查 GPU 和容器配置")
            if "failed to load model" in lower or "error loading model" in lower:
                raise RuntimeError("模型权重加载失败，请检查模型文件和 AI 服务日志")
            raise RuntimeError("Qwen 模型运行失败，请查看 AI 服务日志")
        return result.stdout.decode("utf-8", errors="replace").strip()
