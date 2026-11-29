"""Validate local repository layout without downloading or loading weights."""

import json
from pathlib import Path


def validate_model_path(name: str, path: Path) -> None:
    if not path.exists():
        hint = ""
        if name == "clip":
            hint = "；请安装 Chinese-CLIP ViT-B/16 官方 .pt 权重，OpenCLIP 权重不能直接替代"
        if name == "blip":
            hint = "；请放置包含配置、处理器和全部权重的 BLIP-2 本地目录"
        raise ValueError(f"本地模型不存在: {path}{hint}")
    if name in {"clip", "clip_large", "yolo"}:
        if not path.is_file() or path.stat().st_size == 0:
            raise ValueError("请选择非空的模型权重文件")
        if name == "yolo" and path.suffix.lower() != ".pt":
            raise ValueError("YOLO 目标检测需要 .pt 权重")
    elif name == "insightface":
        if not path.is_dir() or path.parent.name != "models":
            raise ValueError("InsightFace 需要 <root>/models/<模型名> 目录")
        if len(list(path.glob("*.onnx"))) < 2:
            raise ValueError("InsightFace 至少需要检测和识别两个 ONNX 模型")
    elif name == "translation":
        for filename in ("config.json", "source.spm", "target.spm", "vocab.json", "pytorch_model.bin"):
            if not (path / filename).is_file():
                raise ValueError(f"翻译模型目录缺少 {filename}")
    elif name == "ocr":
        for filename in ("chi_sim.traineddata", "eng.traineddata"):
            weights = path / filename
            if not weights.is_file() or weights.stat().st_size == 0:
                raise ValueError(f"OCR 模型目录缺少 {filename}")
    elif name == "qwen_caption":
        for filename in ("Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf", "mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf"):
            if not (path / filename).is_file():
                raise ValueError(f"Qwen 详细描述模型目录缺少 {filename}")
    elif name == "qwen_abliterated":
        for filename in ("ggml-model-Q4_K_M.gguf", "mmproj-ggml-model-f16.gguf"):
            if not (path / filename).is_file() or (path / filename).stat().st_size == 0:
                raise ValueError(f"Qwen 社区模型目录缺少 {filename}")
    elif name == "gemma_caption":
        for filename in ("gemma-3-4b-it-null-space-abliterated-q4_k_m.gguf", "mmproj-gemma-3-4b-f16.gguf"):
            if not (path / filename).is_file() or (path / filename).stat().st_size == 0:
                raise ValueError(f"Gemma 模型目录缺少 {filename}")
    elif name == "blip_base":
        for filename in ("config.json", "preprocessor_config.json", "vocab.txt", "model.safetensors"):
            if not (path / filename).is_file():
                raise ValueError(f"BLIP Base 模型目录缺少 {filename}")
    elif name == "blip":
        for filename in ("config.json", "preprocessor_config.json", "tokenizer_config.json"):
            config = path / filename
            if not config.is_file():
                raise ValueError(f"BLIP-2 本地目录缺少 {filename}")
            json.loads(config.read_text(encoding="utf-8"))
        if not (list(path.glob("*.safetensors")) or list(path.glob("pytorch_model*.bin"))):
            raise ValueError("BLIP-2 本地目录缺少权重文件")
