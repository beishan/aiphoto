package com.aiphoto.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * Provides a catalog of all supported AI model types and online downloadable models.
 * Multiple capabilities can share one configured model in the AI service.
 */
@Slf4j
@Service
public class ModelCatalogService {
    private static final String TRANSLATION_URL = "https://huggingface.co/Helsinki-NLP/opus-mt-en-zh/resolve/"
            + "408d9bc410a388e1d9aef112a2daba955b945255/";
    private static final String OCR_URL = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/4.1.0/";
    private static final String QWEN_URL = "https://huggingface.co/ggml-org/Qwen2.5-VL-3B-Instruct-GGUF/resolve/"
            + "5037fcf163dd95d1e41d1974465f0898ed108ca2/";
    private static final String ABLITERATED_URL = "https://huggingface.co/huihui-ai/Qwen2.5-VL-3B-Instruct-abliterated/resolve/5172fc6/GGUF/";
    private static final String GEMMA_URL = "https://huggingface.co/jwest33/gemma-3-4b-it-null-space-abliterated-GGUF/resolve/a2ab8c9/";
    private static final String BASE_URL = "https://huggingface.co/Salesforce/blip-image-captioning-base/resolve/"
            + "a0ad1e4f8184ed95d6f80053778ca5b33aa31f5f/";
    private static final String BLIP_ID = "blip2-opt-2.7b";
    private static final String BLIP_SOURCE = "Salesforce/" + BLIP_ID;
    private static final String BLIP_URL = "https://huggingface.co/" + BLIP_SOURCE
            + "/resolve/59a1ef6c1e5117b3f65523d1c6066825bcf315e3/";
    static final long BLIP_DOWNLOAD_BYTES = 15_000_000_000L;

    record DownloadFile(String filename, String url) {}

    List<DownloadFile> getDownloadFiles(String modelId) {
        if ("gemma-3-4b-abliterated".equals(modelId)) {
            return List.of("gemma-3-4b-it-null-space-abliterated-q4_k_m.gguf", "mmproj-gemma-3-4b-f16.gguf").stream()
                    .map(file -> new DownloadFile(file, GEMMA_URL + file)).toList();
        }
        if ("qwen2.5-vl-3b-abliterated".equals(modelId)) {
            return List.of("ggml-model-Q4_K_M.gguf", "mmproj-ggml-model-f16.gguf").stream()
                    .map(file -> new DownloadFile(file, ABLITERATED_URL + file)).toList();
        }
        if ("qwen2.5-vl-3b".equals(modelId)) {
            return List.of("Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf", "mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf").stream()
                    .map(file -> new DownloadFile(file, QWEN_URL + file)).toList();
        }
        if ("blip-base".equals(modelId)) {
            return List.of("config.json", "preprocessor_config.json", "vocab.txt", "tokenizer_config.json",
                    "special_tokens_map.json", "model.safetensors").stream()
                    .map(file -> new DownloadFile(file, BASE_URL + file)).toList();
        }
        if ("opus-mt-en-zh".equals(modelId)) {
            return List.of("config.json", "generation_config.json", "tokenizer_config.json",
                    "source.spm", "target.spm", "vocab.json", "pytorch_model.bin").stream()
                    .map(file -> new DownloadFile(file, TRANSLATION_URL + file)).toList();
        }
        if ("tesseract-zh-en".equals(modelId)) {
            return List.of("chi_sim.traineddata", "eng.traineddata").stream()
                    .map(file -> new DownloadFile(file, OCR_URL + file)).toList();
        }
        if (!BLIP_ID.equals(modelId)) return List.of();
        return List.of("config.json", "generation_config.json", "preprocessor_config.json",
                "processor_config.json", "tokenizer_config.json", "special_tokens_map.json",
                "added_tokens.json", "tokenizer.json", "merges.txt", "vocab.json",
                "model.safetensors.index.json", "model-00001-of-00002.safetensors",
                "model-00002-of-00002.safetensors").stream()
                .map(file -> new DownloadFile(file, BLIP_URL + file)).toList();
    }

    public enum ModelType {
        FACE_DETECTION("face_detection", "人脸检测模型", "InsightFace Detection", "vision"),
        FACE_RECOGNITION("face_recognition", "人脸识别模型", "InsightFace Recognition", "vision"),
        IMAGE_CLASSIFICATION("image_classification", "图片分类模型", "YOLOv8 Classification", "vision"),
        IMAGE_CAPTION("image_caption", "基础图片描述", "BLIP Base", "vision"),
        DETAILED_CAPTION("detailed_caption", "详细图片描述", "Qwen2.5-VL 3B", "vision"),
        COMMUNITY_CAPTION("community_caption", "社区版详细描述", "Qwen2.5-VL 3B 社区版", "vision"),
        GEMMA_CAPTION("gemma_caption", "Gemma 详细描述", "Gemma 3 4B 社区版", "vision"),
        ADVANCED_CAPTION("advanced_caption", "高级图片描述", "BLIP-2 OPT 2.7B", "vision"),
        TRANSLATION("caption_translation", "图片描述英译中", "OPUS-MT en-zh", "vision"),
        OCR("ocr", "OCR 文字识别模型", "Tesseract OCR", "vision"),
        LARGE_VECTOR("image_vector_large", "增强语义向量", "Chinese-CLIP ViT-L/14", "embedding"),
        IMAGE_VECTOR("image_vector", "图片向量模型", "Chinese-CLIP", "embedding"),
        SIMILAR_IMAGE("similar_image", "相似图片识别模型", " perceptual Hash + CLIP", "embedding"),
        DUPLICATE_DETECTION("duplicate_detection", "重复照片检测模型", "pHash + MD5", "utility"),
        CONTENT_SAFETY("content_safety", "内容安全识别模型", "Safety Classifier", "safety"),
        OBJECT_DETECTION("object_detection", "目标检测模型", "YOLOv8 Detection", "vision");

        private final String key;
        private final String label;
        private final String defaultModel;
        private final String category;

        ModelType(String key, String label, String defaultModel, String category) {
            this.key = key;
            this.label = label;
            this.defaultModel = defaultModel;
            this.category = category;
        }

        public String getKey() { return key; }
        public String getLabel() { return label; }
        public String getDefaultModel() { return defaultModel; }
        public String getCategory() { return category; }
    }

    /**
     * Returns the full catalog of model types with metadata.
     */
    public List<Map<String, Object>> getCatalog() {
        return List.of(ModelType.values()).stream().map(t -> Map.<String, Object>of(
                "key", t.getKey(),
                "label", t.getLabel(),
                "defaultModel", t.getDefaultModel(),
                "category", t.getCategory(),
                "modelName", java.util.Objects.toString(getAiServiceModelName(t.getKey()), "")
        )).toList();
    }

    /**
     * Returns the list of online downloadable models.
     * In a production system, this would fetch from a model registry.
     */
    public List<Map<String, Object>> getOnlineModels() {
        // Only list artifacts this service can install and actually run.
        return List.of(
                online("chinese-clip-vit-large", "Chinese-CLIP ViT-L/14", ModelType.LARGE_VECTOR,
                        "https://huggingface.co/OFA-Sys/chinese-clip-vit-large-patch14/resolve/main/clip_cn_vit-l-14.pt",
                        "clip_cn_vit-l-14.pt", 1_630_000_000L, "OFA-Sys/Chinese-CLIP"),
                online("chinese-clip-vit-base", "Chinese-CLIP ViT-B/16", ModelType.IMAGE_VECTOR,
                        "https://huggingface.co/OFA-Sys/chinese-clip-vit-base-patch16/resolve/main/clip_cn_vit-b-16.pt",
                        "clip_cn_vit-b-16.pt", 0, "OFA-Sys/Chinese-CLIP"),
                online("insightface-buffalo-l", "InsightFace buffalo_l", ModelType.FACE_DETECTION,
                        "https://github.com/deepinsight/insightface/releases/download/v0.7/buffalo_l.zip",
                        "buffalo_l.zip", 0, "deepinsight/insightface"),
                online("yolov8n", "YOLOv8n", ModelType.OBJECT_DETECTION,
                        "https://github.com/ultralytics/assets/releases/download/v8.2.0/yolov8n.pt",
                        "yolov8n.pt", 6549796, "ultralytics/assets"),
                online("yolov8s", "YOLOv8s", ModelType.OBJECT_DETECTION,
                        "https://github.com/ultralytics/assets/releases/download/v8.2.0/yolov8s.pt",
                        "yolov8s.pt", 0, "ultralytics/assets"),
                online("tesseract-zh-en", "Tesseract 简体中文 / 英文", ModelType.OCR,
                        OCR_URL + "chi_sim.traineddata", "tesseract-zh-en", 0, "tesseract-ocr/tessdata_fast"),
                online("opus-mt-en-zh", "OPUS-MT 英译中", ModelType.TRANSLATION,
                        TRANSLATION_URL + "config.json", "opus-mt-en-zh", 315_000_000, "Helsinki-NLP/opus-mt-en-zh"),
                online("qwen2.5-vl-3b", "Qwen2.5-VL 3B", ModelType.DETAILED_CAPTION,
                        QWEN_URL + "Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf", "qwen2.5-vl-3b", 2_775_000_000L, "ggml-org"),
                online("qwen2.5-vl-3b-abliterated", "Qwen2.5-VL 3B Abliterated", ModelType.COMMUNITY_CAPTION,
                        ABLITERATED_URL + "ggml-model-Q4_K_M.gguf", "qwen2.5-vl-3b-abliterated", 3_270_000_000L, "huihui-ai"),
                online("gemma-3-4b-abliterated", "Gemma 3 4B Abliterated", ModelType.GEMMA_CAPTION,
                        GEMMA_URL + "gemma-3-4b-it-null-space-abliterated-q4_k_m.gguf", "gemma-3-4b-abliterated", 3_341_000_000L, "jwest33"),
                online("blip-base", "BLIP Base", ModelType.IMAGE_CAPTION,
                        BASE_URL + "config.json", "blip-base", 991_000_000, "Salesforce"),
                online(BLIP_ID, "BLIP-2 OPT 2.7B", ModelType.ADVANCED_CAPTION,
                        BLIP_URL + "config.json", BLIP_ID, BLIP_DOWNLOAD_BYTES, BLIP_SOURCE)
        );
    }

    private Map<String, Object> online(String id, String name, ModelType type,
            String url, String filename, long size, String source) {
        String modelName = getAiServiceModelName(type.getKey());
        return Map.ofEntries(
                Map.entry("id", id), Map.entry("name", name), Map.entry("typeKey", type.getKey()),
                Map.entry("modelName", modelName),
                Map.entry("installedArtifact", ModelArtifactService.artifactPath(modelName, filename)),
                Map.entry("typeLabel", type.getLabel()), Map.entry("version", "gemma_caption".equals(modelName) ? "社区权重" : "官方权重"),
                Map.entry("size", size), Map.entry("device", "ocr".equals(modelName) ? "CPU" : "CPU/GPU"),
                Map.entry("precision", "qwen_caption".equals(modelName) ? "Q4_K_M / Q8_0" : List.of("qwen_abliterated", "gemma_caption").contains(modelName) ? "Q4_K_M / FP16" : modelName.startsWith("blip") ? "GPU FP16 / CPU FP32" : "FP32"),
                Map.entry("performance", "取决于硬件"), Map.entry("source", source),
                Map.entry("url", url), Map.entry("filename", filename));
    }

    /**
     * Maps a model type key to the AI service model name (if supported).
     */
    public String getAiServiceModelName(String typeKey) {
        return switch (typeKey) {
            case "image_vector_large" -> "clip_large";
            case "image_vector", "similar_image" -> "clip";
            case "face_detection", "face_recognition" -> "insightface";
            case "object_detection", "image_classification" -> "yolo";
            case "caption_translation" -> "translation";
            case "ocr" -> "ocr";
            case "image_caption" -> "blip_base";
            case "detailed_caption" -> "qwen_caption";
            case "community_caption" -> "qwen_abliterated";
            case "gemma_caption" -> "gemma_caption";
            case "advanced_caption" -> "blip";
            default -> null; // Not directly supported by AI service yet
        };
    }
}
