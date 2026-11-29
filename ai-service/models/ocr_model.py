"""Offline Chinese and English OCR using Tesseract."""

import io
import os
import re
import subprocess

from PIL import Image

from media import decode_media


class OCRModel:
    def __init__(self, model_path: str):
        self.command = [
            "tesseract", "stdin", "stdout", "--tessdata-dir", model_path,
            "-l", "chi_sim+eng", "--oem", "1", "--psm", "11",
        ]
        # Verify that the installed weights can be loaded before enabling OCR.
        self._recognize(Image.new("RGB", (64, 64), "white"))

    def recognize(self, data: bytes, filename: str) -> str:
        return self._recognize(decode_media(data, filename))

    def _recognize(self, image: Image.Image) -> str:
        image.thumbnail((3000, 3000))
        payload = io.BytesIO()
        image.save(payload, format="PNG")
        try:
            result = subprocess.run(
                self.command, input=payload.getvalue(), capture_output=True, timeout=60,
                env={**os.environ, "OMP_THREAD_LIMIT": "2"},
            )
        except subprocess.TimeoutExpired as exc:
            raise RuntimeError("OCR 识别超时") from exc
        stderr = result.stderr.decode("utf-8", errors="replace")
        if result.returncode or "Failed loading language" in stderr:
            raise RuntimeError(stderr.strip() or "OCR 运行失败")
        text = result.stdout.decode("utf-8").strip()
        return re.sub(r"(?<=[\u3400-\u9fff])[ \t]+(?=[\u3400-\u9fff])", "", text)
