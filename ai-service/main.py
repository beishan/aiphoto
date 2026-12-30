"""aiphoto AI Service - FastAPI application for AI inference."""

import logging
import json
import os
from contextlib import asynccontextmanager
from typing import Literal
from fastapi import FastAPI, File, Form, UploadFile, HTTPException
from pydantic import BaseModel, Field

from model_manager import ModelManager

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger(__name__)

model_manager = ModelManager()


@asynccontextmanager
async def lifespan(app: FastAPI):
    """Validate local models; inference endpoints load them on demand."""
    logger.info("Validating configured local AI models from %s", model_manager.root)
    model_manager.load_enabled()
    logger.info(
        "Local AI model validation complete; at most %s model(s) will stay loaded",
        model_manager.max_loaded_models,
    )
    model_manager.start_idle_worker()
    try:
        yield
    finally:
        model_manager.close()
    logger.info("Shutting down AI service")


app = FastAPI(
    title="aiphoto AI Service",
    description="AI inference service for Chinese-CLIP, InsightFace, YOLOv8, and BLIP-2",
    version=os.getenv("APP_VERSION", "0.26.131"),
    lifespan=lifespan,
)


# Response models
class EmbeddingResponse(BaseModel):
    embedding: list[float]


class FaceResult(BaseModel):
    bbox: dict
    embedding: list[float]
    confidence: float


class FaceDetectionResponse(BaseModel):
    faces: list[FaceResult]


class TagResult(BaseModel):
    name: str
    confidence: float
    category: str


class ClassifyResponse(BaseModel):
    tags: list[TagResult]


class CaptionResponse(BaseModel):
    caption: str


class EmbedTextRequest(BaseModel):
    text: str = Field(min_length=1, max_length=2000)
    model: Literal["clip", "clip_large"] | None = None


class ModelConfigRequest(BaseModel):
    path: str
    enabled: bool = True
    device: Literal["auto", "cpu", "gpu"] | None = None


class BatchEmbedResponse(BaseModel):
    embeddings: list[list[float]]


class HealthResponse(BaseModel):
    status: str
    models: dict


@app.get("/health", response_model=HealthResponse)
def health_check():
    """Check service health and model status."""
    model_states = model_manager.status()["models"]
    enabled_states = [item for item in model_states if item["enabled"]]
    available_count = sum(
        1 for item in enabled_states if item["exists"] and not item["error"]
    )
    if enabled_states and available_count == len(enabled_states):
        status = "healthy"
    elif available_count > 0:
        status = "degraded"
    else:
        status = "unhealthy"
    return HealthResponse(
        status=status,
        models={item["name"]: item["loaded"] for item in model_states},
    )


@app.get("/models")
def model_status():
    """Return local model repository configuration and load status."""
    return model_manager.status()


@app.put("/models/{model_name}")
def configure_model(model_name: str, request: ModelConfigRequest):
    """Persist and load a model from a path below AI_MODEL_ROOT."""
    try:
        return model_manager.update(model_name, request.path, request.enabled, request.device)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


@app.post("/models/{model_name}/reload")
def reload_model(model_name: str):
    """Reload one model without restarting the service."""
    try:
        return model_manager.reload(model_name)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


class IdleReleaseRequest(BaseModel):
    minutes: int = Field(strict=True)


@app.put("/ai/models/idle-release")
def configure_idle_release(request: IdleReleaseRequest):
    try:
        return model_manager.set_idle_minutes(request.minutes)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


@app.post("/ai/models/release-gpu")
def release_gpu():
    return model_manager.release_gpu()


class ModelPhaseRequest(BaseModel):
    model: str


@app.post("/ai/models/prepare", status_code=204)
def prepare_model(request: ModelPhaseRequest):
    try:
        model_manager.prepare(request.model)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


@app.post("/ai/models/release", status_code=204)
def release_model(request: ModelPhaseRequest):
    try:
        model_manager.release(request.model)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


def infer(name, operation):
    # Synchronous endpoints run in FastAPI's worker pool; the lease serializes GPU
    # inference and prevents a concurrent configure/reload from evicting the model.
    with model_manager.use(name) as model:
        if model is None:
            state = model_manager.model_status(name)
            detail = state["error"] or f"{name} 模型未启用，请在设置中启用并配置本地模型"
            raise HTTPException(status_code=503, detail=detail)
        try:
            return operation(model)
        except ValueError as exc:
            raise HTTPException(status_code=422, detail=str(exc)) from exc
        except Exception as exc:
            logger.exception("%s inference failed", name)
            raise HTTPException(status_code=500, detail=str(exc)) from exc


@app.post("/ai/embed-large", response_model=EmbeddingResponse)
def embed_large(file: UploadFile = File(...)):
    data = file.file.read()
    return EmbeddingResponse(embedding=infer("clip_large", lambda model: model.encode_image(data, file.filename or "")))


@app.post("/ai/embed", response_model=EmbeddingResponse)
def embed(file: UploadFile = File(...)):
    data = file.file.read()
    return EmbeddingResponse(embedding=infer("clip", lambda model: model.encode_image(data, file.filename)))


@app.post("/ai/detect-faces", response_model=FaceDetectionResponse)
def detect_faces(file: UploadFile = File(...)):
    data = file.file.read()
    faces = infer("insightface", lambda model: model.detect(data, file.filename))
    return FaceDetectionResponse(faces=[FaceResult(
        bbox=dict(zip(("x", "y", "w", "h"), map(float, face.bbox))),
        embedding=list(map(float, face.embedding)), confidence=float(face.confidence)
    ) for face in faces])


@app.post("/ai/classify", response_model=ClassifyResponse)
def classify(file: UploadFile = File(...)):
    data = file.file.read()
    tags = infer("yolo", lambda model: model.detect(data, filename=file.filename))
    return ClassifyResponse(tags=[TagResult(name=tag.name, confidence=tag.confidence,
                                          category=tag.category) for tag in tags])


@app.post("/ai/ocr")
def recognize_text(file: UploadFile = File(...)):
    data = file.file.read()
    return {"text": infer("ocr", lambda model: model.recognize(data, file.filename or ""))}


@app.post("/ai/caption-detailed", response_model=CaptionResponse)
def caption_detailed(file: UploadFile = File(...), prompt: str | None = Form(default=None, max_length=2000),
                     model: Literal["qwen_caption", "qwen_abliterated", "gemma_caption"] = Form(default="qwen_caption")):
    data = file.file.read()
    if model == "gemma_caption":
        prompt = (prompt or "请详细描述照片中可见的内容。") + (
            '\n请严格只输出一个 JSON 对象，不要使用 Markdown 或额外说明。必须包含以下字段：'
            '"tags"（可见内容的中文短标签数组，最多 20 个），'
            '"summary"（一至两句简略描述），"behavior"（可见的动作或行为，没有则为空字符串），'
            '"description"（尽可能完整详细的中文描述）。只描述可见内容，不猜测。'
        )
    return CaptionResponse(caption=infer(model, lambda instance: instance.describe(data, file.filename or "", prompt)))


@app.post("/ai/caption-chat", response_model=CaptionResponse)
def caption_chat(file: UploadFile = File(...), messages: str = Form(..., max_length=12000),
                 model: Literal["qwen_caption", "qwen_abliterated", "gemma_caption"] = Form(default="qwen_caption")):
    try:
        history = json.loads(messages)
        if not isinstance(history, list) or not 1 <= len(history) <= 12:
            raise ValueError("对话记录数量无效")
        if any(not isinstance(item, dict) or item.get("role") not in ("user", "assistant")
               or not isinstance(item.get("content"), str) or not item["content"].strip()
               or len(item["content"]) > 1000 for item in history):
            raise ValueError("对话内容无效")
        if history[-1]["role"] != "user":
            raise ValueError("最后一条消息必须是用户问题")
    except (ValueError, TypeError) as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    transcript = "\n".join(
        f"{'用户' if item['role'] == 'user' else '助手'}：{item['content']}"
        for item in history
    )
    prompt = ("请结合这张照片和以下对话，用中文回答最后一个用户的问题。"
              "只依据照片中可见的内容，不确定的细节请说明。\n" + transcript + "\n助手：")
    data = file.file.read()
    return CaptionResponse(caption=infer(model, lambda instance: instance.describe(data, file.filename or "", prompt)))


@app.post("/ai/caption-base", response_model=CaptionResponse)
def caption_base(file: UploadFile = File(...), prompt: str | None = Form(default=None, max_length=2000)):
    data = file.file.read()
    return CaptionResponse(caption=infer("blip_base", lambda model: model.generate_caption(
        data, file.filename or "", prompt) if prompt else model.generate_caption(data, file.filename or "")))


@app.post("/ai/caption", response_model=CaptionResponse)
def caption(file: UploadFile = File(...), prompt: str | None = Form(default=None, max_length=2000)):
    data = file.file.read()
    text = infer("blip", lambda model: model.generate_caption(
        data, filename=file.filename, prompt=prompt) if prompt else model.generate_caption(data, filename=file.filename))
    return CaptionResponse(caption=text)


@app.post("/ai/translate-caption")
def translate_caption(request: EmbedTextRequest):
    return {"caption": infer("translation", lambda model: model.translate(request.text))}


@app.post("/ai/embed-text", response_model=EmbeddingResponse)
def embed_text(request: EmbedTextRequest):
    text = request.text.strip()
    if not text:
        raise HTTPException(status_code=422, detail="搜索文字不能为空")
    with model_manager.lock:
        model_name = request.model or ("clip_large" if model_manager.model_status("clip_large")["enabled"] else "clip")
        return EmbeddingResponse(embedding=infer(model_name, lambda model: model.encode_text(text)))


@app.post("/ai/batch-embed", response_model=BatchEmbedResponse)
def batch_embed(files: list[UploadFile] = File(...)):
    def encode(model):
        return [model.encode_image(file.file.read(), file.filename) for file in files]
    return BatchEmbedResponse(embeddings=infer("clip", encode))
