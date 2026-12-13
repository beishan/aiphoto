package com.aiphoto.service;

import com.aiphoto.async.PhotoIndexingService;
import com.aiphoto.entity.AiTask;
import com.aiphoto.entity.Photo;
import com.aiphoto.repository.AiTaskRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@RequiredArgsConstructor
public class AutomaticPhotoIndexingService {
    private static final String PREFERENCE = "ai_automatic_index_stages";
    private static final List<String> STAGES = List.of(
            "clip", "clip_large", "insightface", "yolo", "ocr", "blip_base", "translation",
            "blip", "qwen_caption", "qwen_abliterated", "gemma_caption");
    private static final List<String> DEFAULT_STAGES = STAGES.subList(0, 7);

    private final SettingService settings;
    private final AiTaskRepository tasks;
    private final PhotoIndexingService indexing;
    private final ObjectMapper mapper;

    public void schedule(Photo photo) {
        Long userId = photo.getAiOwnerId();
        List<String> stages = stagesFor(userId);
        if (stages.isEmpty()) return;

        List<Long> ids = List.of(photo.getId());
        AiTask task = new AiTask();
        task.setType(AiTask.TaskType.INDEX);
        task.setIndexUserId(userId);
        try {
            task.setPhotoIdsJson(mapper.writeValueAsString(ids));
            task.setRequestJson(mapper.writeValueAsString(Map.of(
                    "ids", ids, "stages", stages, "automatic", true)));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法保存自动 AI 索引任务参数", exception);
        }
        Long taskId = tasks.save(task).getId();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    indexing.indexSelectedStages(taskId, ids, userId, stages);
                }
            });
        } else {
            indexing.indexSelectedStages(taskId, ids, userId, stages);
        }
    }

    private List<String> stagesFor(Long userId) {
        String saved = userId == null ? null : settings.getSetting(userId, PREFERENCE);
        if (saved != null) {
            try {
                var value = mapper.readTree(saved);
                if (value != null && value.isArray()) {
                    var selected = new java.util.HashSet<String>();
                    value.forEach(stage -> { if (stage.isTextual()) selected.add(stage.asText()); });
                    return STAGES.stream().filter(selected::contains).toList();
                }
            } catch (JsonProcessingException ignored) {
                // Fall back to the standard stages for an unreadable preference.
            }
        }
        return DEFAULT_STAGES;
    }
}
