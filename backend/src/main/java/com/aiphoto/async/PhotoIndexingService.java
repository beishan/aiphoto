package com.aiphoto.async;

import com.aiphoto.ai.AiServiceClient;
import com.aiphoto.ai.AiThresholds;
import com.aiphoto.dto.TaskProgressDTO;
import com.aiphoto.entity.AiTask;
import com.aiphoto.entity.Photo;
import com.aiphoto.repository.AiTaskRepository;
import com.aiphoto.repository.PhotoRepository;
import com.aiphoto.service.SettingService;
import com.aiphoto.storage.LocalStorageService;
import com.aiphoto.websocket.ProgressWebSocketHandler;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.PageRequest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.aiphoto.entity.AiTask.TaskStatus;

@Slf4j
@Component
@RequiredArgsConstructor
public class PhotoIndexingService {
    private final AiServiceClient aiServiceClient;
    private final PhotoRepository photoRepository;
    private final AiTaskRepository aiTaskRepository;
    private final ProgressWebSocketHandler progressHandler;
    private final LocalStorageService storageService;
    private final SettingService settingService;
    private final IndexResultService resultService;
    private final ObjectMapper objectMapper;
    private final Object taskMonitor = new Object();
    private final java.util.Set<Long> activeTasks = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public boolean isTaskActive(Long id) {
        return activeTasks.contains(id);
    }

    private final java.util.concurrent.locks.ReentrantLock indexingLock =
            new java.util.concurrent.locks.ReentrantLock(true);
    private volatile boolean shuttingDown;

    @EventListener(ContextClosedEvent.class)
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public void prepareForShutdown() {
        shuttingDown = true;
        synchronized (taskMonitor) {
            taskMonitor.notifyAll();
        }
    }

    public AiTask control(Long id, String action) {
        synchronized (taskMonitor) {
            AiTask task = aiTaskRepository.findById(id).orElseThrow(
                    () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "任务不存在"));
            if (task.getType() != AiTask.TaskType.INDEX || action == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持此任务操作");
            }
            TaskStatus status = task.getStatus();
            boolean running = status == TaskStatus.PENDING || status == TaskStatus.RUNNING;
            TaskStatus next = switch (action) {
                case "pause" -> running ? TaskStatus.PAUSED : null;
                case "resume" -> status == TaskStatus.PAUSED ? TaskStatus.RUNNING : null;
                case "stop" -> running || status == TaskStatus.PAUSED ? TaskStatus.STOPPED : null;
                default -> null;
            };
            if (next == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "任务当前状态不支持此操作");
            }
            task.setStatus(next);
            if (next == TaskStatus.STOPPED) task.setFinishedAt(LocalDateTime.now());
            aiTaskRepository.save(task);
            taskMonitor.notifyAll();
            return task;
        }
    }

    private void awaitRunnable(AiTask task) {
        synchronized (taskMonitor) {
            while (true) {
                if (shuttingDown || Thread.currentThread().isInterrupted()) throw new IndexInterrupted();
                TaskStatus status = aiTaskRepository.findById(task.getId()).orElseThrow().getStatus();
                if (status == TaskStatus.STOPPED) throw new IndexStopped();
                if (status != TaskStatus.PAUSED) return;
                try {
                    taskMonitor.wait();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IndexInterrupted();
                }
            }
        }
    }

    private static class IndexStopped extends RuntimeException {}

    private static class IndexInterrupted extends RuntimeException {}

    private void saveProgress(AiTask task) {
        synchronized (taskMonitor) {
            awaitRunnable(task);
            aiTaskRepository.save(task);
        }
    }

    public record IndexPlan(long maxId, long total, boolean clipLarge, boolean clip, boolean faces, boolean tags, boolean caption, boolean ocr, boolean translation, boolean baseCaption, boolean detailed, boolean community, boolean gemma) {
        public IndexPlan(long maxId, long total, boolean clipLarge, boolean clip, boolean faces, boolean tags, boolean caption, boolean ocr, boolean translation, boolean baseCaption, boolean detailed) {
            this(maxId, total, clipLarge, clip, faces, tags, caption, ocr, translation, baseCaption, detailed, false, false);
        }
    }

    private static final Set<String> PHOTO_STAGES = Set.of(
            "clip", "clip_large", "insightface", "yolo", "ocr", "blip_base", "blip",
            "qwen_caption", "qwen_abliterated", "gemma_caption");

    public void validateSelectedStages(List<String> stages) {
        validateStages(stages, false);
        requireEnabledStages(stages, aiServiceClient.modelStatus());
    }

    private void validateStages(List<String> stages, boolean includeTranslation) {
        if (stages.isEmpty() || stages.stream().anyMatch(stage -> stage == null
                || !(PHOTO_STAGES.contains(stage) || (includeTranslation && "translation".equals(stage))))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择有效的 AI 检测项目");
        }
    }

    private void requireEnabledStages(List<String> stages, AiServiceClient.ModelOverview models) {
        if (stages.stream().anyMatch(stage -> !models.enabled(stage))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "所选项目的模型尚未启用，请先在模型管理中启用");
        }
    }

    public IndexPlan planPendingPhotos(boolean advancedCaption, boolean detailed) {
        return planPendingPhotos(advancedCaption, detailed ? List.of("qwen_caption") : List.of());
    }

    public IndexPlan planPendingPhotos(boolean advancedCaption, List<String> detailedModels) {
        validateDetailedModels(detailedModels);
        var models = aiServiceClient.modelStatus();
        if (detailedModels.stream().anyMatch(model -> !models.enabled(model))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "所选详细描述模型尚未启用");
        }
        return buildIndexPlan(stage -> switch (stage) {
            case "blip" -> advancedCaption && models.enabled(stage);
            case "qwen_caption", "qwen_abliterated", "gemma_caption" -> detailedModels.contains(stage);
            default -> models.enabled(stage);
        });
    }

    public IndexPlan planPendingPhotos(List<String> stages) {
        validateStages(stages, true);
        requireEnabledStages(stages, aiServiceClient.modelStatus());
        return buildIndexPlan(stages::contains);
    }

    private IndexPlan buildIndexPlan(Predicate<String> enabled) {
        long max = photoRepository.maxPhotoId();
        boolean clipLarge = enabled.test("clip_large");
        boolean clip = enabled.test("clip");
        boolean faces = enabled.test("insightface");
        boolean tags = enabled.test("yolo");
        boolean caption = enabled.test("blip");
        boolean baseCaption = enabled.test("blip_base");
        boolean ocr = enabled.test("ocr");
        boolean translation = enabled.test("translation");
        boolean detailed = enabled.test("qwen_caption");
        boolean community = enabled.test("qwen_abliterated");
        boolean gemma = enabled.test("gemma_caption");
        long total = photoRepository.countPendingIndex(0, max, clipLarge, clip, faces, tags, caption, ocr,
                translation, baseCaption, detailed, community, gemma);
        return new IndexPlan(max, total, clipLarge, clip, faces, tags, caption, ocr, translation,
                baseCaption, detailed, community, gemma);
    }

    public void validateDetailedModels(List<String> models) {
        if (models == null || models.stream().anyMatch(model -> model == null || !List.of("qwen_caption", "qwen_abliterated", "gemma_caption").contains(model))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "详细描述模型无效");
        }
    }

    public record PendingTask(Long id, int count) {}

    @Transactional
    public PendingTask preparePendingTask(AiTask task, IndexPlan plan) {
        task.setIndexPlanJson(json(plan));
        var saved = aiTaskRepository.save(task);
        int count = photoRepository.snapshotPendingIndex(saved.getId(), 0, plan.maxId(), plan.clipLarge(),
                plan.clip(), plan.faces(), plan.tags(), plan.caption(), plan.ocr(), plan.translation(),
                plan.baseCaption(), plan.detailed(), plan.community(), plan.gemma());
        saved.setResultJson(json(Map.of("planned", count, "processed", 0, "succeeded", 0, "failed", 0)));
        return new PendingTask(saved.getId(), count);
    }

    @Async
    public void indexPendingPhotos(Long taskId, IndexPlan plan, long count, Long userId) {
        runIndex(taskId, null, userId, plan, plan.caption(), plan.detailed(), null, List.of(), count, false);
    }

    @Async
    public void indexPhotos(Long taskId, List<Long> photoIds) {
        indexPhotos(taskId, photoIds, null);
    }

    @Async
    public void indexPhotos(Long taskId, List<Long> photoIds, Long requestingUserId) {
        runIndex(taskId, photoIds, requestingUserId, null, false, false, null, List.of());
    }

    @Async
    public void indexPhotos(Long taskId, List<Long> photoIds, Long userId, boolean advancedCaption) {
        runIndex(taskId, photoIds, userId, null, advancedCaption, false, null, List.of());
    }

    @Async
    public void indexPhotos(Long taskId, List<Long> photoIds, Long userId, boolean advancedCaption, boolean detailed) {
        runIndex(taskId, photoIds, userId, null, advancedCaption, detailed, null, List.of());
    }

    @Async
    public void indexPhotosWithModels(Long taskId, List<Long> photoIds, Long userId, boolean advancedCaption, List<String> models) {
        runIndex(taskId, photoIds, userId, null, advancedCaption, models.contains("qwen_caption"), null, models);
    }

    @Async
    public void indexSelectedStages(Long taskId, List<Long> photoIds, Long userId, List<String> selected) {
        runIndex(taskId, photoIds, userId, null, selected.contains("blip"), selected.contains("qwen_caption"), selected, List.of());
    }

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    private record StoredOptions(boolean advancedCaption, boolean detailedCaption, List<String> stages,
            List<String> detailedModels) {}

    @Async
    public void resumeInterruptedTask(Long taskId) {
        AiTask task = aiTaskRepository.findById(taskId).orElse(null);
        if (!canStart(task) || task.getStatus() == TaskStatus.PAUSED || isTaskActive(taskId)) return;
        try {
            List<Long> ids = objectMapper.readValue(task.getPhotoIdsJson() == null ? "[]" : task.getPhotoIdsJson(),
                    new com.fasterxml.jackson.core.type.TypeReference<List<Long>>() {});
            var options = task.getRequestJson() == null ? new StoredOptions(false, false, null, null)
                    : objectMapper.readValue(task.getRequestJson(), StoredOptions.class);
            List<String> detailedModels = options.detailedModels() == null
                    ? options.detailedCaption() ? List.of("qwen_caption") : List.of() : options.detailedModels();
            IndexPlan plan = null;
            if (ids.isEmpty()) {
                if (task.getIndexPlanJson() != null) {
                    plan = objectMapper.readValue(task.getIndexPlanJson(), IndexPlan.class);
                } else {
                    var counts = aiTaskRepository.indexCounts(taskId);
                    long planned = task.getResultJson() == null ? 0
                            : objectMapper.readTree(task.getResultJson()).path("planned").asLong();
                    if (planned <= 0 || counts.getPlanned() != planned) {
                        finishUnrecoverableTask(taskId, "旧版任务缺少完整照片清单，请重新执行补建任务");
                        return;
                    }
                    plan = options.stages() != null ? buildIndexPlan(options.stages()::contains)
                            : planPendingPhotos(options.advancedCaption(), detailedModels);
                }
            }
            List<String> selected = ids.isEmpty() ? null : options.stages();
            boolean advanced = plan != null ? plan.caption()
                    : selected == null ? options.advancedCaption() : selected.contains("blip");
            boolean detailed = plan != null ? plan.detailed()
                    : selected == null ? detailedModels.contains("qwen_caption") : selected.contains("qwen_caption");
            runIndex(taskId, ids.isEmpty() ? null : ids, task.getIndexUserId(), plan, advanced, detailed,
                    selected, detailedModels, 0, true);
        } catch (Exception exception) {
            log.warn("Cannot recover AI indexing task {}", taskId, exception);
            finishUnrecoverableTask(taskId, "无法恢复索引任务：" + error(exception));
        }
    }

    private void finishUnrecoverableTask(Long taskId, String reason) {
        synchronized (taskMonitor) {
            AiTask task = aiTaskRepository.findById(taskId).orElse(null);
            if (!canStart(task) || isTaskActive(taskId) || task.getStatus() == TaskStatus.PAUSED) return;
            task.setStatus(TaskStatus.STOPPED);
            task.setFinishedAt(LocalDateTime.now());
            task.setResultJson(json(Map.of("error", reason)));
            aiTaskRepository.save(task);
        }
    }

    private boolean canStart(AiTask task) {
        return !shuttingDown && task != null && task.getType() == AiTask.TaskType.INDEX
                && List.of(TaskStatus.PENDING, TaskStatus.RUNNING, TaskStatus.PAUSED).contains(task.getStatus());
    }

    private void runIndex(Long taskId, List<Long> photoIds, Long userId, IndexPlan plan, boolean advancedCaption,
            boolean detailed, List<String> selected, List<String> detailedModels) {
        runIndex(taskId, photoIds, userId, plan, advancedCaption, detailed, selected, detailedModels, photoIds.size(), false);
    }

    private void runIndex(Long taskId, List<Long> photoIds, Long requestingUserId, IndexPlan plan, boolean advancedCaption, boolean detailed, List<String> selected, List<String> detailedModels, long total, boolean recovering) {
        AiTask task = aiTaskRepository.findById(taskId).orElse(null);
        if (!canStart(task) || !activeTasks.add(taskId)) return;
        boolean interrupted = false;
        boolean locked = false;
        String activePhase = null;
        List<Map<String, Object>> failures = new ArrayList<>();
        long succeeded = 0;
        long failed = 0;
        long processed = 0;
        Map<String, String> stages = new LinkedHashMap<>();
        try {
            indexingLock.lockInterruptibly();
            locked = true;
            if (plan == null) aiTaskRepository.snapshotSelectedPhotos(taskId);
            if (recovering) {
                if (plan != null && task.getIndexPlanJson() == null) task.setIndexPlanJson(json(plan));
                aiTaskRepository.requeueInterruptedPhoto(taskId);
                var counts = aiTaskRepository.indexCounts(taskId);
                total = counts.getPlanned();
                succeeded = counts.getSucceeded();
                failed = counts.getFailed();
                processed = succeeded + failed;
                if (failed > 0) {
                    for (var row : aiTaskRepository.findPhotoResults(taskId, "FAILED", PageRequest.of(0, 100))) {
                        failures.add(Map.of("photoId", row.getPhotoId(),
                                "stages", objectMapper.readTree(row.getErrorsJson() == null ? "{}" : row.getErrorsJson())));
                    }
                }
                task.setProgress((int) Math.min(99, processed * 100 / Math.max(1, total)));
                task.setResultJson(json(Map.of("planned", total, "processed", processed, "succeeded", succeeded,
                        "failed", failed, "failures", failures)));
            }
            synchronized (taskMonitor) {
                awaitRunnable(task);
                task.setStatus(TaskStatus.RUNNING);
                aiTaskRepository.save(task);
            }
            var models = aiServiceClient.modelStatus();
            boolean isolatePhases = plan != null || total > 1;
            var phases = new ArrayList<>(List.of("insightface", "yolo", "clip_large", "clip", "ocr",
                    "blip_base", "blip", "qwen_caption", "qwen_abliterated", "translation", "gemma_caption"));
            phases.removeIf(phase -> selected != null ? !selected.contains(phase) : switch (phase) {
                case "insightface" -> plan != null && !plan.faces();
                case "yolo" -> plan != null && !plan.tags();
                case "clip_large" -> plan != null && !plan.clipLarge();
                case "clip" -> plan != null && !plan.clip();
                case "ocr" -> plan != null && !plan.ocr();
                case "blip_base" -> plan != null && !plan.baseCaption();
                case "blip" -> !advancedCaption;
                case "qwen_caption" -> !detailed;
                case "qwen_abliterated" -> !detailedModels.contains(phase) && (plan == null || !plan.community());
                case "gemma_caption" -> !detailedModels.contains(phase) && (plan == null || !plan.gemma());
                case "translation" -> (plan != null && !plan.translation()) || !models.enabled(phase);
                default -> false;
            });
            if (selected == null && plan == null) {
                phases.removeIf(phase -> !models.enabled(phase) && !phase.equals("qwen_caption"));
            }
            if (phases.isEmpty()) phases.add("storage");
            for (int phaseIndex = 0; phaseIndex < phases.size(); phaseIndex++) {
                String phase = phases.get(phaseIndex);
                boolean lastPhase = phaseIndex == phases.size() - 1;
                long phaseProcessed = processed;
                var ids = plan == null && !recovering ? photoIds.iterator() : pendingPhotos(taskId);
                while (ids.hasNext()) {
                    awaitRunnable(task);
                    stages.clear();
                    Long id = ids.next();
                    var previous = aiTaskRepository.pendingPhotoResult(taskId, id);
                    String savedStages = previous == null ? null : previous.getStagesJson();
                    String savedErrors = previous == null ? null : previous.getErrorsJson();
                    Map<String, String> previousStages = readStageMap(savedStages);
                    Map<String, String> errors = readStageMap(savedErrors);
                    aiTaskRepository.savePhotoResult(taskId, id, "RUNNING", savedStages, savedErrors);
                    task.setProgress((int) Math.min(99, 100.0 *
                            (phaseIndex + (double) phaseProcessed / Math.max(1, total)) / phases.size()));
                    Photo photo = photoRepository.findById(id).orElse(null);
                    if (photo == null || photo.getDeletedAt() != null) {
                        errors.put("photo", "照片不存在或已删除");
                    } else {
                        boolean phaseRecorded = previousStages.containsKey(phase)
                                && !List.of("pending", "running", "stopped").contains(previousStages.get(phase));
                        boolean translate = phase.equals("translation") && !phaseRecorded && models.enabled(phase);
                        if (!phaseRecorded && !phase.equals("storage")) {
                            boolean indexed = switch (phase) {
                                case "clip_large" -> photo.getLargeEmbedding() != null;
                                case "clip" -> photo.getEmbedding() != null;
                                case "insightface" -> photo.isFacesIndexed();
                                case "yolo" -> photo.isTagsIndexed();
                                case "ocr" -> photo.isOcrIndexed();
                                case "blip_base" -> photo.getBaseCaption() != null;
                                case "blip" -> photo.isCaptionIndexed();
                                case "qwen_caption" -> selected == null && photo.getDetailedCaption() != null;
                                case "qwen_abliterated" -> selected == null && photo.getDetailedCaptionAbliterated() != null;
                                case "gemma_caption" -> selected == null && photo.getDetailedCaptionGemma() != null;
                                case "translation" -> photo.getAiCaptionZh() != null;
                                default -> false;
                            };
                            boolean enabled = models.enabled(phase)
                                    || (phase.equals("qwen_caption") && plan == null && selected == null);
                            stages.put(phase, stageStatus(enabled, indexed));
                        }
                        try {
                            boolean needsImage = !phase.equals("translation") && "pending".equals(stages.get(phase));
                            if (isolatePhases && activePhase == null && (needsImage || translate)) {
                                aiServiceClient.prepareModel(phase);
                                activePhase = phase;
                            }
                            if (needsImage) {
                                report(task, total, processed, succeeded, failed, id, photo.getOriginalFilename(),
                                        "读取文件", "storage", stages, failures);
                            }
                            byte[] data = needsImage ? storageService.downloadBytes(photo.getFilePath()) : null;
                            if (needsImage && !"failed".equals(previousStages.get("storage"))) {
                                stages.put("storage", "completed");
                            } else {
                                stages.remove("storage");
                            }
                            String filename = photo.getOriginalFilename();
                            if ("pending".equals(stages.get("clip_large"))) {
                                report(task, total, processed, succeeded, failed, id, filename, "生成增强语义向量", "clip_large", stages, failures);
                                stage(errors, stages, "clip_large", () -> resultService.saveLargeEmbedding(id,
                                        aiServiceClient.embedLarge(data, filename).getEmbedding()));
                            }
                            if ("pending".equals(stages.get("clip"))) {
                                report(task, total, processed, succeeded, failed, id, filename, "生成语义向量", "clip", stages, failures);
                                stage(errors, stages, "clip", () -> resultService.saveEmbedding(id,
                                        aiServiceClient.embed(data, filename).getEmbedding()));
                            }
                            if ("pending".equals(stages.get("insightface"))) {
                                report(task, total, processed, succeeded, failed, id, filename, "检测和识别人脸", "insightface", stages, failures);
                                stage(errors, stages, "insightface", () -> {
                                    Long settingsUser = photo.getAiOwnerId() == null ? requestingUserId : photo.getAiOwnerId();
                                    String value = settingsUser == null ? null : settingService.getSetting(
                                            settingsUser, "ai_face_cluster_threshold");
                                    double distance = AiThresholds.distance(AiThresholds.similarity(value, 0.5));
                                    resultService.saveFaces(id, aiServiceClient.detectFaces(data, filename), distance);
                                });
                            }
                            if ("pending".equals(stages.get("yolo"))) {
                                report(task, total, processed, succeeded, failed, id, filename, "检测物体和生成标签", "yolo", stages, failures);
                                stage(errors, stages, "yolo", () -> resultService.saveTags(id,
                                        aiServiceClient.classify(data, filename)));
                            }
                            if ("pending".equals(stages.get("ocr"))) {
                                report(task, total, processed, succeeded, failed, id, filename, "OCR 文字识别", "ocr", stages, failures);
                                stage(errors, stages, "ocr", () -> resultService.saveOcr(id,
                                        aiServiceClient.recognizeText(data, filename).text()));
                            }
                            if ("pending".equals(stages.get("blip_base"))) {
                                report(task, total, processed, succeeded, failed, id, filename, "生成基础描述", "blip_base", stages, failures);
                                stage(errors, stages, "blip_base", () -> resultService.saveBaseCaption(id,
                                        aiServiceClient.baseCaption(data, filename).getCaption()));
                            }
                            if ("pending".equals(stages.get("blip"))) {
                                report(task, total, processed, succeeded, failed, id, filename, "生成高级描述", "blip", stages, failures);
                                stage(errors, stages, "blip", () -> resultService.saveCaption(id,
                                        aiServiceClient.caption(data, filename).getCaption()));
                            }
                            if ("pending".equals(stages.get("qwen_caption"))) {
                                report(task, total, processed, succeeded, failed, id, filename, "生成详细描述", "qwen_caption", stages, failures);
                                stage(errors, stages, "qwen_caption", () -> {
                                    String caption = aiServiceClient.detailedCaption(data, filename,
                                            requestingUserId == null ? null : settingService.getSetting(
                                                    requestingUserId, "ai_detailed_caption_prompt")).getCaption();
                                    if (selected == null) resultService.saveDetailedCaption(id, caption);
                                    else resultService.saveDetailedCaption(id, caption, true);
                                });
                            }
                            if ("pending".equals(stages.get("qwen_abliterated"))) {
                                report(task, total, processed, succeeded, failed, id, filename, "生成社区版详细描述", "qwen_abliterated", stages, failures);
                                stage(errors, stages, "qwen_abliterated", () -> resultService.saveCommunityCaption(id,
                                        aiServiceClient.communityCaption(data, filename, requestingUserId == null ? null
                                                : settingService.getSetting(requestingUserId, "ai_qwen_abliterated_prompt")).getCaption()));
                            }
                            if ("pending".equals(stages.get("gemma_caption"))) {
                                report(task, total, processed, succeeded, failed, id, filename, "生成 Gemma 详细描述", "gemma_caption", stages, failures);
                                stage(errors, stages, "gemma_caption", () -> resultService.saveGemmaCaption(id,
                                        aiServiceClient.gemmaCaption(data, filename, requestingUserId == null ? null
                                                : settingService.getSetting(requestingUserId, "ai_gemma_caption_prompt")).getCaption()));
                            }
                            if (translate && photo.getBaseCaptionZh() == null
                                    && !"completed".equals(previousStages.get("translation_base"))) {
                                String caption = photo.getBaseCaption();
                                if (caption != null && !caption.isBlank()) {
                                    report(task, total, processed, succeeded, failed, id, filename, "翻译基础描述", "translation_base", stages, failures);
                                    stage(errors, stages, "translation_base", () -> resultService.saveBaseCaptionTranslation(
                                            id, caption, aiServiceClient.translateCaption(caption)));
                                }
                            }
                            if (translate && photo.getAiCaptionZh() == null) {
                                String caption = photo.getAiCaption();
                                if (caption != null && !caption.isBlank()) {
                                    report(task, total, processed, succeeded, failed, id, filename, "翻译图片描述", "translation", stages, failures);
                                    stage(errors, stages, "translation", () -> resultService.saveCaptionTranslation(
                                            id, caption, aiServiceClient.translateCaption(caption)));
                                } else {
                                    stages.put("translation", "skipped");
                                }
                            }
                            if (translate && "pending".equals(stages.get("translation"))) {
                                stages.put("translation", "skipped");
                            }
                        } catch (IndexInterrupted interruptedTask) {
                            throw interruptedTask;
                        } catch (IndexStopped stopped) {
                            stages.replaceAll((stage, status) -> "running".equals(status) ? "stopped" : status);
                            previousStages.putAll(stages);
                            aiTaskRepository.savePhotoResult(taskId, id, "STOPPED", json(previousStages), json(errors));
                            throw stopped;
                        } catch (Exception exception) {
                            stages.put("storage", "failed");
                            errors.put("storage", error(exception));
                            stages.put(phase, "failed");
                        }
                    }
                    if (shuttingDown || Thread.currentThread().isInterrupted()) throw new IndexInterrupted();
                    previousStages.putAll(stages);
                    stages.clear();
                    stages.putAll(previousStages);
                    aiTaskRepository.savePhotoResult(taskId, id, !lastPhase ? "PENDING"
                            : errors.isEmpty() ? "COMPLETED" : "FAILED",
                            json(stages), json(errors));
                    phaseProcessed++;
                    if (!lastPhase) continue;
                    if (errors.isEmpty()) succeeded++;
                    else {
                        failed++;
                        if (failures.size() < 100) failures.add(Map.of("photoId", id, "stages", errors));
                    }
                    processed++;
                    if (processed % 10 == 0 || processed == total) {
                        saveProgress(task);
                        send(task, "已处理 " + processed + "/" + total);
                    }
                }
                releasePhase(activePhase);
                activePhase = null;
                saveProgress(task);
            }
            task.setStatus(failed == 0 ? AiTask.TaskStatus.COMPLETED : AiTask.TaskStatus.FAILED);
            task.setProgress(100);
            task.setResultJson(json(Map.of("total", processed, "planned", total, "succeeded", succeeded,
                    "failed", failed, "failures", failures, "failuresTruncated", failed > failures.size(), "stages", total == 1 ? stages : Map.of())));
        } catch (InterruptedException interruptedTask) {
            Thread.currentThread().interrupt();
            interrupted = true;
        } catch (IndexInterrupted interruptedTask) {
            interrupted = true;
        } catch (IndexStopped stopped) {
            task.setStatus(TaskStatus.STOPPED);
        } catch (Exception exception) {
            log.error("AI indexing failed", exception);
            task.setStatus(AiTask.TaskStatus.FAILED);
            task.setResultJson(json(Map.of("error", error(exception))));
        } finally {
            try {
                releasePhase(activePhase);
            } finally {
                if (locked) indexingLock.unlock();
            }
            boolean finished = false;
            try {
                synchronized (taskMonitor) {
                    if (!interrupted && !shuttingDown && !Thread.currentThread().isInterrupted()) {
                        var current = aiTaskRepository.findById(taskId).orElseThrow();
                        if (current.getStatus() == TaskStatus.STOPPED || task.getStatus() == TaskStatus.STOPPED) {
                            task.setStatus(TaskStatus.STOPPED);
                            task.setResultJson(json(Map.of("total", processed, "planned", total, "succeeded", succeeded,
                                    "failed", failed, "failures", failures, "failuresTruncated", failed > failures.size(), "stages", total == 1 ? stages : Map.of())));
                        }
                        task.setFinishedAt(LocalDateTime.now());
                        aiTaskRepository.save(task);
                        finished = true;
                    }
                }
            } finally {
                activeTasks.remove(taskId);
            }
            if (finished) send(task, task.getStatus() == TaskStatus.COMPLETED
                    ? "AI 分析完成" : task.getStatus() == TaskStatus.STOPPED
                    ? "AI 分析已停止" : "部分 AI 分析失败，成功阶段已保存，可重试未完成阶段");
        }
    }

    private java.util.Iterator<Long> pendingPhotos(Long taskId) {
        return new java.util.Iterator<>() {
            private long cursor;
            private java.util.Iterator<Long> batch = List.<Long>of().iterator();

            public boolean hasNext() {
                if (!batch.hasNext()) {
                    batch = aiTaskRepository.pendingPhotoIds(taskId, cursor, PageRequest.of(0, 100)).iterator();
                }
                return batch.hasNext();
            }

            public Long next() {
                cursor = batch.next();
                return cursor;
            }
        };
    }

    private Map<String, String> readStageMap(String value) throws JsonProcessingException {
        return value == null ? new LinkedHashMap<>() : objectMapper.readValue(value, new TypeReference<>() {});
    }

    private void releasePhase(String phase) {
        if (phase == null || phase.equals("storage")) return;
        try {
            aiServiceClient.releaseModel(phase);
        } catch (Exception exception) {
            log.warn("Could not release indexing model {}", phase, exception);
        }
    }

    private void report(AiTask task, long total, long processed, long succeeded, long failed,
            Long photoId, String filename, String stage, String stageKey,
            Map<String, String> stages, List<Map<String, Object>> failures) {
        stages.put(stageKey, "running");
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("planned", total);
        details.put("processed", processed);
        details.put("succeeded", succeeded);
        details.put("failed", failed);
        details.put("photoId", photoId);
        details.put("filename", filename == null ? "" : filename);
        details.put("stage", stage);
        details.put("stages", stages);
        details.put("updatedAt", LocalDateTime.now().toString());
        details.put("failures", failures);
        task.setResultJson(json(details));
        saveProgress(task);
    }
    private String stageStatus(boolean enabled, boolean indexed) {
        if (!enabled) return "disabled";
        return indexed ? "existing" : "pending";
    }

    private void stage(Map<String, String> errors, Map<String, String> stages, String name, Runnable action) {
        try {
            action.run();
            stages.put(name, "completed");
        } catch (Exception exception) {
            log.warn("AI stage {} failed: {}", name, error(exception));
            stages.put(name, "failed");
            errors.put(name, error(exception));
        }
    }

    private String error(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            return "{\"error\":\"无法保存 AI 任务结果\"}";
        }
    }

    private void send(AiTask task, String message) {
        TaskProgressDTO dto = new TaskProgressDTO();
        dto.setTaskId(task.getId());
        dto.setType(task.getType().name());
        dto.setStatus(task.getStatus().name());
        dto.setProgress(task.getProgress());
        dto.setMessage(message);
        progressHandler.sendProgress(dto);
    }
}
