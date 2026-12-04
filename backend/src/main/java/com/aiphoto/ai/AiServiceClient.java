package com.aiphoto.ai;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class AiServiceClient {

    @Value("${app.ai-service-url}")
    private String aiServiceUrl;

    private final RestTemplate restTemplate;

    public void prepareModel(String model) {
        restTemplate.postForLocation(aiServiceUrl + "/ai/models/prepare", Map.of("model", model));
    }

    public void releaseModel(String model) {
        restTemplate.postForLocation(aiServiceUrl + "/ai/models/release", Map.of("model", model));
    }

    public ModelOverview modelStatus() {
        ModelOverview overview = restTemplate.getForObject(aiServiceUrl + "/models", ModelOverview.class);
        if (overview == null || overview.getModels() == null) {
            throw new IllegalStateException("AI 服务未返回模型状态");
        }
        return overview;
    }

    @Data
    public static class ModelOverview {
        private List<ModelState> models;

        public boolean enabled(String name) {
            return models.stream().anyMatch(model -> name.equals(model.getName()) && model.isEnabled());
        }
    }

    @Data
    public static class ModelState {
        private String name;
        private boolean enabled;
        private boolean exists;
        private boolean loaded;
        private String error;
    }

    /**
     * Generate CLIP embedding for an image.
     */
    public EmbeddingResponse embedLarge(byte[] imageData, String filename) {
        return postImage("/ai/embed-large", imageData, filename, EmbeddingResponse.class);
    }

    public EmbeddingResponse embed(byte[] imageData, String filename) {
        return postImage("/ai/embed", imageData, filename, EmbeddingResponse.class);
    }

    /**
     * Generate CLIP embedding for text.
     */
    public EmbeddingResponse embedText(String text) {
        return embedText(text, null);
    }

    public EmbeddingResponse embedText(String text, String model) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, String> body = model == null ? Map.of("text", text) : Map.of("text", text, "model", model);
        HttpEntity<Map<String, String>> requestEntity = new HttpEntity<>(body, headers);
        ResponseEntity<EmbeddingResponse> response = restTemplate.exchange(
                aiServiceUrl + "/ai/embed-text",
                HttpMethod.POST,
                requestEntity,
                EmbeddingResponse.class
        );
        return response.getBody();
    }

    /**
     * Detect faces in an image.
     */
    public FaceDetectionResponse detectFaces(byte[] imageData, String filename) {
        return postImage("/ai/detect-faces", imageData, filename, FaceDetectionResponse.class);
    }

    /**
     * Classify image using YOLOv8.
     */
    public ClassifyResponse classify(byte[] imageData, String filename) {
        return postImage("/ai/classify", imageData, filename, ClassifyResponse.class);
    }

    /**
     * Generate caption using BLIP-2.
     */
    public CaptionResponse detailedCaption(byte[] data, String filename, String prompt) {
        return postImage("/ai/caption-detailed", data, filename, CaptionResponse.class, prompt);
    }

    public CaptionResponse communityCaption(byte[] data, String filename, String prompt) {
        return postImage("/ai/caption-detailed", data, filename, CaptionResponse.class, prompt, "prompt", "qwen_abliterated");
    }

    public CaptionResponse gemmaCaption(byte[] data, String filename, String prompt) {
        return postImage("/ai/caption-detailed", data, filename, CaptionResponse.class, prompt, "prompt", "gemma_caption");
    }

    public CaptionResponse captionChat(byte[] data, String filename, String messages) {
        return postImage("/ai/caption-chat", data, filename, CaptionResponse.class, messages, "messages");
    }

    public CaptionResponse captionChat(byte[] data, String filename, String messages, String model) {
        return postImage("/ai/caption-chat", data, filename, CaptionResponse.class, messages, "messages", model);
    }

    public CaptionResponse baseCaption(byte[] imageData, String filename) {
        return postImage("/ai/caption-base", imageData, filename, CaptionResponse.class);
    }

    public CaptionResponse baseCaption(byte[] imageData, String filename, String prompt) {
        return postImage("/ai/caption-base", imageData, filename, CaptionResponse.class, prompt);
    }

    public CaptionResponse caption(byte[] imageData, String filename) {
        return postImage("/ai/caption", imageData, filename, CaptionResponse.class);
    }

    public CaptionResponse caption(byte[] imageData, String filename, String prompt) {
        return postImage("/ai/caption", imageData, filename, CaptionResponse.class, prompt);
    }

    /**
     * Batch embed multiple images.
     */
    public BatchEmbedResponse batchEmbed(List<byte[]> images, List<String> filenames) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);

        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        for (int i = 0; i < images.size(); i++) {
            final String filename = filenames.get(i);
            final byte[] imageData = images.get(i);
            body.add("files", new ByteArrayResource(imageData) {
                @Override
                public String getFilename() {
                    return filename;
                }
            });
        }

        HttpEntity<MultiValueMap<String, Object>> requestEntity = new HttpEntity<>(body, headers);
        ResponseEntity<BatchEmbedResponse> response = restTemplate.exchange(
                aiServiceUrl + "/ai/batch-embed",
                HttpMethod.POST,
                requestEntity,
                BatchEmbedResponse.class
        );
        return response.getBody();
    }

    private <T> T postImage(String path, byte[] imageData, String filename, Class<T> responseType) {
        return postImage(path, imageData, filename, responseType, null);
    }

    private <T> T postImage(String path, byte[] imageData, String filename, Class<T> responseType, String prompt) {
        return postImage(path, imageData, filename, responseType, prompt, "prompt");
    }

    private <T> T postImage(String path, byte[] imageData, String filename, Class<T> responseType, String prompt, String field) {
        return postImage(path, imageData, filename, responseType, prompt, field, null);
    }

    private <T> T postImage(String path, byte[] imageData, String filename, Class<T> responseType, String prompt, String field, String model) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);

        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(imageData) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        if (prompt != null && !prompt.isBlank()) body.add(field, prompt);
        if (model != null) body.add("model", model);

        HttpEntity<MultiValueMap<String, Object>> requestEntity = new HttpEntity<>(body, headers);
        ResponseEntity<T> response = restTemplate.exchange(
                aiServiceUrl + path,
                HttpMethod.POST,
                requestEntity,
                responseType
        );
        return response.getBody();
    }

    @Data
    public static class EmbeddingResponse {
        private List<Float> embedding;
    }

    @Data
    public static class FaceDetectionResponse {
        private List<FaceResult> faces;

        @Data
        public static class FaceResult {
            private BBox bbox;
            private List<Float> embedding;
            private Double confidence;
        }

        @Data
        public static class BBox {
            private Double x;
            private Double y;
            private Double w;
            private Double h;
        }
    }

    @Data
    public static class ClassifyResponse {
        private List<TagResult> tags;

        @Data
        public static class TagResult {
            private String name;
            private Double confidence;
            private String category;
        }
    }

    public String translateCaption(String caption) {
        var response = restTemplate.postForObject(aiServiceUrl + "/ai/translate-caption",
                Map.of("text", caption), CaptionResponse.class);
        return response == null ? null : response.getCaption();
    }

    public OcrResponse recognizeText(byte[] data, String filename) {
        return postImage("/ai/ocr", data, filename, OcrResponse.class);
    }

    public record OcrResponse(String text) {}

    @Data
    public static class CaptionResponse {
        private String caption;
    }

    @Data
    public static class BatchEmbedResponse {
        private List<List<Float>> embeddings;
    }
}
