package com.aiphoto.controller;

import com.aiphoto.entity.AiTask;
import com.aiphoto.async.PhotoIndexingService;
import com.aiphoto.repository.AiTaskRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.List;

@RestController
@RequestMapping("/api/tasks")
@RequiredArgsConstructor
public class TaskController {

    private final AiTaskRepository aiTaskRepository;
    private final PhotoIndexingService photoIndexingService;
    private final com.aiphoto.repository.UserRepository users;
    private final com.aiphoto.repository.PhotoRepository photos;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;

    @PostMapping("/{id}/retry")
    public java.util.Map<String, Object> retry(@PathVariable Long id,
                                               org.springframework.security.core.Authentication authentication) {
        AiTask previous = aiTaskRepository.findById(id).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "任务不存在"));
        if (previous.getType() != AiTask.TaskType.INDEX
                || !List.of(AiTask.TaskStatus.COMPLETED, AiTask.TaskStatus.FAILED, AiTask.TaskStatus.STOPPED).contains(previous.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "仅已结束的照片索引任务可以重新执行");
        }
        if (photoIndexingService.isTaskActive(id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "任务正在结束当前阶段，请稍后重新执行");
        }
        try {
            var ids = mapper.readValue(previous.getPhotoIdsJson() == null ? "[]" : previous.getPhotoIdsJson(),
                    new com.fasterxml.jackson.core.type.TypeReference<List<Long>>() {});
            boolean legacy = previous.getRequestJson() == null;
            boolean automatic = !legacy && mapper.readTree(previous.getRequestJson()).path("automatic").asBoolean();
            var request = legacy ? new PhotoController.IndexSelectedRequest(ids, false, false, null)
                    : mapper.readValue(previous.getRequestJson(), PhotoController.IndexSelectedRequest.class);
            if (legacy && ids.size() == 1 && previous.getResultJson() != null) {
                var stagesNode = mapper.readTree(previous.getResultJson()).path("stages");
                var selected = new java.util.ArrayList<String>();
                for (String stage : List.of("clip", "clip_large", "insightface", "yolo", "ocr", "blip_base", "blip", "qwen_caption", "qwen_abliterated", "gemma_caption")) {
                    String state = stagesNode.path(stage).asText("");
                    if (!state.isEmpty() && !List.of("disabled", "skipped").contains(state)) selected.add(stage);
                }
                if (!selected.isEmpty()) request = new PhotoController.IndexSelectedRequest(ids, false, false, selected);
            }
            if (!automatic && !ids.isEmpty() && request.stages() != null) {
                photoIndexingService.validateSelectedStages(request.stages());
            }
            if (request.detailedModels() != null) {
                photoIndexingService.validateDetailedModels(request.detailedModels());
                if (!request.detailedModels().isEmpty()) photoIndexingService.validateSelectedStages(request.detailedModels());
            }
            Long userId = users.findByUsername(authentication.getName()).orElseThrow(
                    () -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户不存在")).getId();
            PhotoIndexingService.IndexPlan plan = null;
            if (ids.isEmpty()) {
                if (request.stages() != null) {
                    plan = photoIndexingService.planPendingPhotos(request.stages());
                } else {
                    plan = request.detailedModels() == null
                            ? photoIndexingService.planPendingPhotos(request.advancedCaption(), request.detailedCaption())
                            : photoIndexingService.planPendingPhotos(request.advancedCaption(), request.detailedModels());
                }
                if (plan.total() == 0) return java.util.Map.of("taskId", 0, "message", "没有需要补建的照片", "legacy", legacy);
            } else if (photos.findAllById(ids).size() != ids.size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "部分照片不存在或已删除");
            }
            AiTask task = new AiTask();
            task.setType(AiTask.TaskType.INDEX);
            task.setPhotoIdsJson(mapper.writeValueAsString(ids));
            task.setRequestJson(automatic ? previous.getRequestJson() : mapper.writeValueAsString(request));
            Long indexUserId = automatic ? previous.getIndexUserId() : userId;
            task.setIndexUserId(indexUserId);
            if (plan != null) {
                var pending = photoIndexingService.preparePendingTask(task, plan);
                photoIndexingService.indexPendingPhotos(pending.id(), plan, pending.count(), userId);
                return java.util.Map.of("taskId", pending.id(), "legacy", legacy);
            }
            task = aiTaskRepository.save(task);
            if (request.stages() != null) photoIndexingService.indexSelectedStages(task.getId(), ids, indexUserId, request.stages());
            else if (request.detailedModels() != null) {
                photoIndexingService.indexPhotosWithModels(task.getId(), ids, userId, request.advancedCaption(), request.detailedModels());
            }
            else photoIndexingService.indexPhotos(task.getId(), ids, userId, request.advancedCaption(), request.detailedCaption());
            return java.util.Map.of("taskId", task.getId(), "legacy", legacy);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "任务参数无法读取", exception);
        }
    }

    @PostMapping("/{id}/control")
    public AiTask control(@PathVariable Long id, @RequestBody TaskControl request) {
        AiTask task = photoIndexingService.control(id, request.action());
        if ("resume".equals(request.action()) && !photoIndexingService.isTaskActive(id)) {
            photoIndexingService.resumeInterruptedTask(id);
        }
        return task;
    }

    public record TaskControl(String action) {}

    @GetMapping
    public ResponseEntity<Page<AiTask>> listTasks(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "all") String status) {
        var pageable = PageRequest.of(page, size);
        return ResponseEntity.ok(switch (status) {
            case "all" -> aiTaskRepository.findAllByOrderByCreatedAtDescIdDesc(pageable);
            case "running" -> aiTaskRepository.findByStatusInOrderByCreatedAtDescIdDesc(
                    List.of(AiTask.TaskStatus.PENDING, AiTask.TaskStatus.RUNNING, AiTask.TaskStatus.PAUSED), pageable);
            case "completed" -> aiTaskRepository.findByStatusInOrderByCreatedAtDescIdDesc(
                    List.of(AiTask.TaskStatus.COMPLETED), pageable);
            case "failed" -> aiTaskRepository.findByStatusInOrderByCreatedAtDescIdDesc(
                    List.of(AiTask.TaskStatus.FAILED), pageable);
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "无效的任务状态");
        });
    }

    @GetMapping("/{id}/photos")
    public Page<AiTaskRepository.PhotoResult> listTaskPhotos(@PathVariable Long id,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "6") int size,
            @RequestParam(defaultValue = "all") String status) {
        if (page < 0 || size < 1 || size > 50 || !List.of(
                "all", "processed", "PENDING", "RUNNING", "COMPLETED", "FAILED", "STOPPED", "UNKNOWN").contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "无效的任务照片分页或状态");
        }
        var task = aiTaskRepository.findById(id)
                .filter(value -> value.getType() == AiTask.TaskType.INDEX)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "照片索引任务不存在"));
        return aiTaskRepository.findPhotoResults(task.getId(), status, PageRequest.of(page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<AiTask> getTask(@PathVariable Long id) {
        return aiTaskRepository.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
