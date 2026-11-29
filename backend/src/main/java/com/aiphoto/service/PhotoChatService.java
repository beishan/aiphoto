package com.aiphoto.service;

import com.aiphoto.ai.AiServiceClient;
import com.aiphoto.async.IndexResultService;
import com.aiphoto.repository.PhotoRepository;
import com.aiphoto.storage.LocalStorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;

@Service
@RequiredArgsConstructor
public class PhotoChatService {
    private final PhotoRepository photos;
    private final LocalStorageService storage;
    private final AiServiceClient ai;
    private final IndexResultService results;
    private final ObjectMapper mapper;

    public record Message(String role, String content) {}

    public String testCaption(Long id, String model, String prompt) throws Exception {
        try {
            return runCaptionTest(id, model, prompt);
        } catch (HttpStatusCodeException exception) {
            String detail = "AI 服务返回 HTTP " + exception.getStatusCode().value();
            try {
                var value = mapper.readTree(exception.getResponseBodyAsString()).path("detail");
                if (value.isTextual() && !value.asText().isBlank()) detail = value.asText();
            } catch (Exception ignored) {
                // Some proxies return HTML rather than the AI service error.
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, detail, exception);
        } catch (ResourceAccessException exception) {
            boolean timeout = exception.getCause() instanceof java.net.SocketTimeoutException;
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    timeout ? "等待 AI 服务响应超时，请查看 AI 服务日志" : "无法连接 AI 服务，请检查容器状态", exception);
        }
    }

    private String runCaptionTest(Long id, String model, String prompt) throws Exception {
        if (model == null || !List.of("qwen_caption", "qwen_abliterated", "gemma_caption", "blip", "blip_base", "ocr", "yolo", "insightface", "clip", "clip_large").contains(model)
                || prompt == null || prompt.length() > 2000
                || (prompt.isBlank() && List.of("qwen_caption", "qwen_abliterated", "gemma_caption").contains(model))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择有效的模型和指令");
        }
        var photo = photos.findById(id).filter(value -> value.getDeletedAt() == null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "照片不存在"));
        if (!ai.modelStatus().enabled(model)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先在模型管理启用所选模型");
        }
        byte[] data = storage.downloadBytes(photo.getFilePath());
        String filename = photo.getOriginalFilename();
        switch (model) {
            case "ocr": {
                var result = ai.recognizeText(data, filename);
                if (result == null || result.text() == null) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "OCR 未返回结果");
                return result.text().isBlank() ? "未识别到文字" : result.text();
            }
            case "yolo": return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(ai.classify(data, filename));
            case "insightface": return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(ai.detectFaces(data, filename));
            case "clip": return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(ai.embed(data, filename));
            case "clip_large": return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(ai.embedLarge(data, filename));
            default: break;
        }
        var response = switch (model) {
            case "qwen_caption" -> ai.detailedCaption(data, photo.getOriginalFilename(), prompt);
            case "qwen_abliterated" -> ai.communityCaption(data, photo.getOriginalFilename(), prompt);
            case "gemma_caption" -> ai.gemmaCaption(data, photo.getOriginalFilename(), prompt);
            case "blip" -> ai.caption(data, photo.getOriginalFilename(), prompt);
            case "blip_base" -> ai.baseCaption(data, photo.getOriginalFilename(), prompt);
            default -> throw new IllegalArgumentException("不支持的模型");
        };
        if (response == null || response.getCaption() == null || response.getCaption().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "模型未返回描述");
        }
        return response.getCaption();
    }

    public String chat(Long id, List<Message> messages) throws Exception {
        return chat(id, messages, null);
    }

    public String chat(Long id, List<Message> messages, String requestedModel) throws Exception {
        String model = captionModel(requestedModel);
        if (messages == null || messages.isEmpty() || messages.size() > 12
                || messages.stream().anyMatch(message -> message == null
                        || message.role() == null || !List.of("user", "assistant").contains(message.role())
                        || message.content() == null || message.content().isBlank() || message.content().length() > 1000)
                || !"user".equals(messages.get(messages.size() - 1).role())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "对话内容无效");
        }
        var photo = photos.findById(id).filter(value -> value.getDeletedAt() == null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "照片不存在"));
        if (!ai.modelStatus().enabled(model)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先在模型管理启用所选视觉模型");
        }
        byte[] image = storage.downloadBytes(photo.getFilePath());
        String history = mapper.writeValueAsString(messages);
        var response = "qwen_caption".equals(model) ? ai.captionChat(image, photo.getOriginalFilename(), history)
                : ai.captionChat(image, photo.getOriginalFilename(), history, model);
        if (response == null || response.getCaption() == null || response.getCaption().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "所选模型未返回回复");
        }
        return response.getCaption();
    }

    public void saveCaption(Long id, String text) {
        saveCaption(id, text, null);
    }

    public void saveCaption(Long id, String text, String requestedModel) {
        String model = captionModel(requestedModel);
        if (text == null || text.isBlank() || text.length() > 5000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "描述需要 1 至 5000 个字符");
        }
        photos.findById(id).filter(value -> value.getDeletedAt() == null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "照片不存在"));
        switch (model) {
            case "qwen_caption" -> results.saveDetailedCaption(id, text.trim(), true);
            case "qwen_abliterated" -> results.saveCommunityCaption(id, text.trim());
            case "gemma_caption" -> results.saveGemmaCaption(id, text.trim());
            default -> throw new IllegalStateException("不支持的视觉模型");
        }
    }

    private String captionModel(String model) {
        if (model == null || model.isBlank()) return "qwen_caption";
        if (!List.of("qwen_caption", "qwen_abliterated", "gemma_caption").contains(model)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该模型不支持照片对话");
        }
        return model;
    }
}
