package com.aiphoto.async;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.aiphoto.ai.AiServiceClient;
import com.aiphoto.entity.AiTask;
import com.aiphoto.entity.Photo;
import com.aiphoto.repository.*;
import com.aiphoto.service.SettingService;
import com.aiphoto.storage.LocalStorageService;
import com.aiphoto.websocket.ProgressWebSocketHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PhotoIndexingServiceTest {
    @Test
    void plansMissingCaptionsForEverySelectedModel() {
        var client = mock(AiServiceClient.class);
        var photos = mock(PhotoRepository.class);
        var models = new AiServiceClient.ModelOverview();
        models.setModels(List.of(state("qwen_abliterated"), state("gemma_caption")));
        when(client.modelStatus()).thenReturn(models);
        when(photos.maxPhotoId()).thenReturn(20L);
        when(photos.countPendingIndex(0, 20, false, false, false, false, false, false, false, false, false, true, true))
                .thenReturn(3L);
        var service = new PhotoIndexingService(client, photos, mock(AiTaskRepository.class),
                mock(ProgressWebSocketHandler.class), mock(LocalStorageService.class), mock(SettingService.class),
                mock(IndexResultService.class), new ObjectMapper());

        var plan = service.planPendingPhotos(false, List.of("qwen_abliterated", "gemma_caption"));

        assertThat(plan.total()).isEqualTo(3);
        assertThat(plan.community()).isTrue();
        assertThat(plan.gemma()).isTrue();
        assertThat(plan.detailed()).isFalse();
    }

    @Test
    void pendingIndexExecutesOnlySelectedMissingStages() throws Exception {
        var client = mock(AiServiceClient.class);
        var photos = mock(PhotoRepository.class);
        var tasks = mock(AiTaskRepository.class);
        var storage = mock(LocalStorageService.class);
        var writer = mock(IndexResultService.class);
        var service = new PhotoIndexingService(client, photos, tasks, mock(ProgressWebSocketHandler.class),
                storage, mock(SettingService.class), writer, new ObjectMapper());
        var models = new AiServiceClient.ModelOverview();
        models.setModels(List.of(state("clip"), state("translation"), state("qwen_caption"),
                state("qwen_abliterated"), state("gemma_caption")));
        when(client.modelStatus()).thenReturn(models);
        when(photos.maxPhotoId()).thenReturn(1L);
        when(photos.countPendingIndex(0, 1, false, false, false, false, false, false, false, false, true, true, true))
                .thenReturn(1L);
        when(tasks.pendingPhotoIds(eq(12L), eq(0L), any())).thenReturn(List.of(1L, 2L));
        var task = new AiTask();
        task.setId(12L);
        task.setType(AiTask.TaskType.INDEX);
        when(tasks.findById(12L)).thenReturn(Optional.of(task));
        var photo = new Photo();
        photo.setFilePath("photo.jpg");
        photo.setOriginalFilename("photo.jpg");
        photo.setBaseCaption("Already indexed");
        photo.setDetailedCaption("Existing Qwen original");
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(photos.findById(2L)).thenReturn(Optional.of(photo));
        byte[] data = {1};
        when(storage.downloadBytes("photo.jpg")).thenReturn(data);
        var answer = new AiServiceClient.CaptionResponse();
        answer.setCaption("New caption");
        when(client.communityCaption(data, "photo.jpg", null)).thenReturn(answer);
        when(client.gemmaCaption(data, "photo.jpg", null)).thenReturn(answer);

        var plan = service.planPendingPhotos(List.of("qwen_caption", "qwen_abliterated", "gemma_caption"));
        assertThat(plan.total()).isEqualTo(1L);
        service.indexPendingPhotos(12L, plan, 2L, 2L);

        verify(client, times(2)).modelStatus();
        var order = inOrder(client);
        order.verify(client).prepareModel("qwen_abliterated");
        order.verify(client, times(2)).communityCaption(data, "photo.jpg", null);
        order.verify(client).releaseModel("qwen_abliterated");
        order.verify(client).prepareModel("gemma_caption");
        order.verify(client, times(2)).gemmaCaption(data, "photo.jpg", null);
        order.verify(client).releaseModel("gemma_caption");
        verifyNoMoreInteractions(client);
        verify(writer).saveCommunityCaption(1L, "New caption");
        verify(writer).saveGemmaCaption(1L, "New caption");
        assertThat(task.getStatus()).isEqualTo(AiTask.TaskStatus.COMPLETED);
    }

    @Test
    void selectedGemmaUsesItsPromptAndStoresSeparateCaption() throws Exception {
        var client = mock(AiServiceClient.class);
        var photos = mock(PhotoRepository.class);
        var tasks = mock(AiTaskRepository.class);
        var storage = mock(LocalStorageService.class);
        var writer = mock(IndexResultService.class);
        var settings = mock(SettingService.class);
        var service = new PhotoIndexingService(client, photos, tasks,
                mock(ProgressWebSocketHandler.class), storage, settings, writer, new ObjectMapper());
        var task = new AiTask();
        task.setId(32L);
        task.setType(AiTask.TaskType.INDEX);
        var photo = new Photo();
        photo.setFilePath("photo.jpg");
        photo.setOriginalFilename("photo.jpg");
        var models = new AiServiceClient.ModelOverview();
        models.setModels(List.of(state("gemma_caption"), state("qwen_caption")));
        var answer = new AiServiceClient.CaptionResponse();
        answer.setCaption("Gemma 结果");
        byte[] image = {1};
        when(tasks.findById(32L)).thenReturn(Optional.of(task));
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(storage.downloadBytes("photo.jpg")).thenReturn(image);
        when(client.modelStatus()).thenReturn(models);
        when(settings.getSetting(1L, "ai_gemma_caption_prompt")).thenReturn("描述衣着");
        when(client.gemmaCaption(image, "photo.jpg", "描述衣着")).thenReturn(answer);

        service.indexSelectedStages(32L, List.of(1L), 1L, List.of("gemma_caption"));

        verify(writer).saveGemmaCaption(1L, "Gemma 结果");
        verify(client, never()).detailedCaption(any(), any(), any());
        assertThat(task.getStatus()).isEqualTo(AiTask.TaskStatus.COMPLETED);
    }

    @Test
    void selectedCaptionModelsUseTheirOwnPromptsAndSaveSeparateResults() throws Exception {
        var client = mock(AiServiceClient.class);
        var photos = mock(PhotoRepository.class);
        var tasks = mock(AiTaskRepository.class);
        var storage = mock(LocalStorageService.class);
        var writer = mock(IndexResultService.class);
        var settings = mock(SettingService.class);
        var service = new PhotoIndexingService(client, photos, tasks,
                mock(ProgressWebSocketHandler.class), storage, settings, writer, new ObjectMapper());
        var task = new AiTask();
        task.setId(31L);
        task.setType(AiTask.TaskType.INDEX);
        var photo = new Photo();
        photo.setFilePath("photo.jpg");
        photo.setOriginalFilename("photo.jpg");
        var models = new AiServiceClient.ModelOverview();
        models.setModels(List.of(state("qwen_caption"), state("qwen_abliterated")));
        var original = new AiServiceClient.CaptionResponse();
        original.setCaption("原版结果");
        var community = new AiServiceClient.CaptionResponse();
        community.setCaption("社区版结果");
        byte[] image = {1};
        when(tasks.findById(31L)).thenReturn(Optional.of(task));
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(storage.downloadBytes("photo.jpg")).thenReturn(image);
        when(client.modelStatus()).thenReturn(models);
        when(settings.getSetting(1L, "ai_detailed_caption_prompt")).thenReturn("原版指令");
        when(settings.getSetting(1L, "ai_qwen_abliterated_prompt")).thenReturn("社区版指令");
        when(client.detailedCaption(image, "photo.jpg", "原版指令")).thenReturn(original);
        when(client.communityCaption(image, "photo.jpg", "社区版指令")).thenReturn(community);

        service.indexSelectedStages(31L, List.of(1L), 1L, List.of("qwen_caption", "qwen_abliterated"));

        verify(writer).saveDetailedCaption(1L, "原版结果", true);
        verify(writer).saveCommunityCaption(1L, "社区版结果");
        assertThat(task.getStatus()).isEqualTo(AiTask.TaskStatus.COMPLETED);
    }

    @Test
    void selectingDetailedCaptionOnlyReplacesThatResult() throws Exception {
        var client = mock(AiServiceClient.class);
        var photos = mock(PhotoRepository.class);
        var tasks = mock(AiTaskRepository.class);
        var storage = mock(LocalStorageService.class);
        var writer = mock(IndexResultService.class);
        var service = new PhotoIndexingService(client, photos, tasks,
                mock(ProgressWebSocketHandler.class), storage, mock(SettingService.class), writer, new ObjectMapper());
        var task = new AiTask();
        task.setId(30L);
        task.setType(AiTask.TaskType.INDEX);
        var photo = new Photo();
        photo.setFilePath("photo.jpg");
        photo.setOriginalFilename("photo.jpg");
        photo.setDetailedCaption("旧描述");
        var models = new AiServiceClient.ModelOverview();
        models.setModels(List.of(state("qwen_caption"), state("clip"), state("ocr")));
        var caption = new AiServiceClient.CaptionResponse();
        caption.setCaption("新描述");
        byte[] image = {1};
        when(tasks.findById(30L)).thenReturn(Optional.of(task));
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(storage.downloadBytes("photo.jpg")).thenReturn(image);
        when(client.modelStatus()).thenReturn(models);
        when(client.detailedCaption(image, "photo.jpg", null)).thenReturn(caption);

        service.indexSelectedStages(30L, List.of(1L), 1L, List.of("qwen_caption"));

        verify(writer).saveDetailedCaption(1L, "新描述", true);
        verify(client, never()).embed(any(), any());
        verify(client, never()).recognizeText(any(), any());
        assertThat(task.getStatus()).isEqualTo(AiTask.TaskStatus.COMPLETED);
    }

    @Test
    void advancedCaptionIsOptInAndDoesNotReplaceTheBaseCaption() throws Exception {
        var client = mock(AiServiceClient.class);
        var photos = mock(PhotoRepository.class);
        var tasks = mock(AiTaskRepository.class);
        var storage = mock(LocalStorageService.class);
        var writer = mock(IndexResultService.class);
        var service = new PhotoIndexingService(client, photos, tasks,
                mock(ProgressWebSocketHandler.class), storage, mock(SettingService.class), writer, new ObjectMapper());
        var task = new AiTask();
        task.setId(21L);
        task.setType(AiTask.TaskType.INDEX);
        var photo = new Photo();
        photo.setFilePath("cat.jpg");
        photo.setOriginalFilename("cat.jpg");
        var models = new AiServiceClient.ModelOverview();
        models.setModels(List.of(state("blip_base"), state("blip")));
        var base = new AiServiceClient.CaptionResponse();
        base.setCaption("A cat");
        var advanced = new AiServiceClient.CaptionResponse();
        advanced.setCaption("A cat resting on a wooden chair");
        byte[] image = {1};
        when(client.modelStatus()).thenReturn(models);
        when(tasks.findById(21L)).thenReturn(Optional.of(task));
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(storage.downloadBytes("cat.jpg")).thenReturn(image);
        when(client.baseCaption(image, "cat.jpg")).thenReturn(base);
        when(client.caption(image, "cat.jpg")).thenReturn(advanced);

        service.indexPhotos(21L, List.of(1L), 1L, false);
        verify(writer).saveBaseCaption(1L, base.getCaption());
        verify(client, never()).caption(any(), any());

        var advancedTask = new AiTask();
        advancedTask.setId(22L);
        advancedTask.setType(AiTask.TaskType.INDEX);
        when(tasks.findById(22L)).thenReturn(Optional.of(advancedTask));
        service.indexPhotos(22L, List.of(1L), 1L, true);
        verify(writer, times(2)).saveBaseCaption(1L, base.getCaption());
        verify(writer).saveCaption(1L, advanced.getCaption());
        assertThat(advancedTask.getStatus()).isEqualTo(AiTask.TaskStatus.COMPLETED);

        verify(client, never()).detailedCaption(any(), any(), any());
        var detailed = new AiServiceClient.CaptionResponse();
        detailed.setCaption("一只猫趴在木椅上，前爪伸向椅面边缘。");
        when(client.detailedCaption(image, "cat.jpg", null)).thenReturn(detailed);
        var detailedTask = new AiTask();
        detailedTask.setId(23L);
        detailedTask.setType(AiTask.TaskType.INDEX);
        when(tasks.findById(23L)).thenReturn(Optional.of(detailedTask));
        service.indexPhotos(23L, List.of(1L), 1L, false, true);
        verify(writer).saveDetailedCaption(1L, detailed.getCaption());
        verify(writer, times(1)).saveCaption(1L, advanced.getCaption());
        assertThat(detailedTask.getStatus()).isEqualTo(AiTask.TaskStatus.COMPLETED);
    }

    @Test
    void translatesExistingCaptionWithoutReadingOrReanalyzingPhoto() throws Exception {
        var client = mock(AiServiceClient.class);
        var photos = mock(PhotoRepository.class);
        var tasks = mock(AiTaskRepository.class);
        var storage = mock(LocalStorageService.class);
        var writer = mock(IndexResultService.class);
        var service = new PhotoIndexingService(client, photos, tasks,
                mock(ProgressWebSocketHandler.class), storage, mock(SettingService.class), writer, new ObjectMapper());
        var task = new AiTask();
        task.setId(19L);
        task.setType(AiTask.TaskType.INDEX);
        var photo = new Photo();
        photo.setAiCaption("A cat on a chair");
        photo.setCaptionIndexed(true);
        var models = new AiServiceClient.ModelOverview();
        models.setModels(List.of(state("blip"), state("translation")));
        when(tasks.findById(19L)).thenReturn(Optional.of(task));
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(client.modelStatus()).thenReturn(models);
        when(client.translateCaption("A cat on a chair")).thenReturn("椅子上的猫");

        service.indexPhotos(19L, List.of(1L));

        verifyNoInteractions(storage);
        verify(client, never()).caption(any(), any());
        verify(writer).saveCaptionTranslation(1L, "A cat on a chair", "椅子上的猫");
        assertThat(task.getStatus()).isEqualTo(AiTask.TaskStatus.COMPLETED);
    }

    @Test
    void stoppingDuringInferenceKeepsCompletedStageAndSkipsTheNextStage() throws Exception {
        var client = mock(AiServiceClient.class);
        var photos = mock(PhotoRepository.class);
        var tasks = mock(AiTaskRepository.class);
        var storage = mock(LocalStorageService.class);
        var writer = mock(IndexResultService.class);
        var service = new PhotoIndexingService(client, photos, tasks,
                mock(ProgressWebSocketHandler.class), storage, mock(SettingService.class), writer, new ObjectMapper());
        var task = new AiTask();
        task.setId(9L);
        task.setType(AiTask.TaskType.INDEX);
        var photo = new Photo();
        photo.setFilePath("photo.png");
        photo.setOriginalFilename("photo.png");
        var models = new AiServiceClient.ModelOverview();
        models.setModels(List.of(state("clip"), state("ocr")));
        var embedding = new AiServiceClient.EmbeddingResponse();
        embedding.setEmbedding(List.of(0.1f));
        byte[] data = {1};
        when(tasks.findById(9L)).thenReturn(Optional.of(task));
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(storage.downloadBytes("photo.png")).thenReturn(data);
        when(client.modelStatus()).thenReturn(models);
        when(client.embed(data, "photo.png")).thenAnswer(call -> {
            service.control(9L, "stop");
            return embedding;
        });

        service.indexPhotos(9L, List.of(1L));

        verify(writer).saveEmbedding(1L, embedding.getEmbedding());
        verify(client, never()).recognizeText(any(), any());
        assertThat(task.getStatus()).isEqualTo(AiTask.TaskStatus.STOPPED);
        assertThat(task.getProgress()).isZero();
    }

    @Test
    void clipFailureDoesNotBlockOtherStagesAndRetriesSkipSavedFaces() throws Exception {
        AiServiceClient client = mock(AiServiceClient.class);
        PhotoRepository photos = mock(PhotoRepository.class);
        AiTaskRepository tasks = mock(AiTaskRepository.class);
        var saved = new java.util.HashMap<Long, AiTaskRepository.PhotoResult>();
        when(tasks.pendingPhotoResult(anyLong(), anyLong()))
                .thenAnswer(call -> saved.get(call.<Long>getArgument(1)));
        doAnswer(call -> {
            var row = mock(AiTaskRepository.PhotoResult.class);
            when(row.getStagesJson()).thenReturn(call.getArgument(3));
            when(row.getErrorsJson()).thenReturn(call.getArgument(4));
            saved.put(call.getArgument(1), row);
            return null;
        }).when(tasks).savePhotoResult(anyLong(), anyLong(), anyString(), nullable(String.class), nullable(String.class));
        LocalStorageService storage = mock(LocalStorageService.class);
        IndexResultService writer = mock(IndexResultService.class);
        SettingService settings = mock(SettingService.class);
        Photo photo = new Photo();
        photo.setId(1L);
        photo.setFilePath("image.jpg");
        photo.setAiOwnerId(42L);
        photo.setOriginalFilename("image.jpg");
        AiTask task = new AiTask();
        task.setId(2L);
        task.setType(AiTask.TaskType.INDEX);
        var models = new AiServiceClient.ModelOverview();
        models.setModels(List.of(state("clip"), state("insightface"), state("yolo"), state("ocr")));
        when(client.modelStatus()).thenReturn(models);
        when(tasks.findById(2L)).thenReturn(Optional.of(task));
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        byte[] data = new byte[]{1};
        when(storage.downloadBytes("image.jpg")).thenReturn(data);
        when(client.embed(data, "image.jpg")).thenThrow(new IllegalStateException("missing weights"));
        var faces = new AiServiceClient.FaceDetectionResponse();
        faces.setFaces(List.of());
        when(client.detectFaces(data, "image.jpg")).thenReturn(faces);
        var tags = new AiServiceClient.ClassifyResponse();
        tags.setTags(List.of());
        when(client.classify(data, "image.jpg")).thenReturn(tags);
        when(client.recognizeText(data, "image.jpg")).thenReturn(new AiServiceClient.OcrResponse("中文 OCR"));
        when(settings.getSetting(42L, "ai_face_cluster_threshold")).thenReturn("80");
        var service = new PhotoIndexingService(client, photos, tasks,
                mock(ProgressWebSocketHandler.class), storage, settings, writer, new ObjectMapper());
        service.indexPhotos(2L, List.of(1L));
        verify(writer).saveFaces(eq(1L), eq(faces), doubleThat(value -> Math.abs(value - 0.2) < 1e-8));
        verify(writer).saveTags(1L, tags);
        verify(writer).saveOcr(1L, "中文 OCR");
        verify(client, never()).caption(any(), any());
        assertThat(task.getStatus()).isEqualTo(AiTask.TaskStatus.FAILED);
        assertThat(task.getResultJson()).contains("clip", "missing weights");
        saved.clear();
        photo.setFacesIndexed(true);
        photo.setTagsIndexed(true);
        photo.setOcrIndexed(true);
        service.indexPhotos(2L, List.of(1L));
        verify(client, times(1)).detectFaces(data, "image.jpg");
        verify(client, times(1)).classify(data, "image.jpg");
        verify(client, times(1)).recognizeText(data, "image.jpg");
    }

    @Test
    void pendingIndexAdvancesPastFailuresAndBoundsDetails() throws Exception {
        var client = mock(AiServiceClient.class);
        var photos = mock(PhotoRepository.class);
        var tasks = mock(AiTaskRepository.class);
        var models = new AiServiceClient.ModelOverview();
        models.setModels(List.of(state("clip")));
        when(client.modelStatus()).thenReturn(models);
        var task = new AiTask(); task.setId(7L); task.setType(AiTask.TaskType.INDEX);
        when(tasks.findById(7L)).thenReturn(Optional.of(task));
        var first = java.util.stream.LongStream.rangeClosed(1, 100).boxed().toList();
        when(photos.snapshotPendingIndex(7, 0, 101, false, true, false, false, false, false, false, false,
                false, false, false)).thenReturn(101);
        when(tasks.save(task)).thenReturn(task);
        when(tasks.pendingPhotoIds(eq(7L), eq(0L), any())).thenReturn(first);
        when(tasks.pendingPhotoIds(eq(7L), eq(100L), any())).thenReturn(List.of(101L));
        var mapper = new ObjectMapper();
        var service = new PhotoIndexingService(client, photos, tasks, mock(ProgressWebSocketHandler.class),
                mock(LocalStorageService.class), mock(SettingService.class), mock(IndexResultService.class), mapper);
        var plan = new PhotoIndexingService.IndexPlan(101, 102, false, true, false, false, false,
                false, false, false, false);
        var pending = service.preparePendingTask(task, plan);
        assertThat(pending.count()).isEqualTo(101);
        assertThat(mapper.readTree(task.getResultJson()).get("planned").asInt()).isEqualTo(101);
        service.indexPendingPhotos(pending.id(), plan, pending.count(), 1L);
        var result = mapper.readTree(task.getResultJson());
        assertThat(result.get("failed").asInt()).isEqualTo(101);
        assertThat(result.get("failures").size()).isEqualTo(100);
        assertThat(result.get("failuresTruncated").asBoolean()).isTrue();
        assertThat(task.getProgress()).isEqualTo(100);
        verify(tasks, times(3)).pendingPhotoIds(eq(7L), anyLong(),
                argThat(page -> page.getPageSize() == 100 && page.getOffset() == 0));
    }

    @Test
    void resumesTheSameBatchUsingSavedProgressAndRequestingAccount() throws Exception {
        var client = mock(AiServiceClient.class);
        var photos = mock(PhotoRepository.class);
        var tasks = mock(AiTaskRepository.class);
        var settings = mock(SettingService.class);
        var storage = mock(LocalStorageService.class);
        var writer = mock(IndexResultService.class);
        var mapper = new ObjectMapper();
        var service = new PhotoIndexingService(client, photos, tasks, mock(ProgressWebSocketHandler.class),
                storage, settings, writer, mapper);
        var task = new AiTask();
        task.setId(27L);
        task.setType(AiTask.TaskType.INDEX);
        task.setStatus(AiTask.TaskStatus.RUNNING);
        task.setPhotoIdsJson("[]");
        task.setIndexUserId(4L);
        task.setIndexPlanJson(mapper.writeValueAsString(new PhotoIndexingService.IndexPlan(
                90, 3, false, false, false, false, false, false, false, false, false, false, true)));
        when(tasks.findById(27L)).thenReturn(Optional.of(task));
        var counts = mock(AiTaskRepository.IndexCounts.class);
        when(counts.getPlanned()).thenReturn(3L);
        when(counts.getSucceeded()).thenReturn(1L);
        when(counts.getFailed()).thenReturn(1L);
        when(tasks.indexCounts(27L)).thenReturn(counts);
        var oldFailure = mock(AiTaskRepository.PhotoResult.class);
        when(oldFailure.getPhotoId()).thenReturn(51L);
        when(oldFailure.getErrorsJson()).thenReturn("{\"gemma_caption\":\"old error\"}");
        when(tasks.findPhotoResults(eq(27L), eq("FAILED"), any()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(oldFailure)));
        when(tasks.pendingPhotoIds(eq(27L), eq(0L), any())).thenReturn(List.of(61L));
        var photo = new Photo();
        photo.setFilePath("queued.jpg");
        photo.setOriginalFilename("queued.jpg");
        when(photos.findById(61L)).thenReturn(Optional.of(photo));
        var models = new AiServiceClient.ModelOverview();
        models.setModels(List.of(state("gemma_caption")));
        when(client.modelStatus()).thenReturn(models);
        byte[] data = {1};
        when(storage.downloadBytes("queued.jpg")).thenReturn(data);
        var response = new AiServiceClient.CaptionResponse();
        response.setCaption("新结果");
        when(settings.getSetting(4L, "ai_gemma_caption_prompt")).thenReturn("账户指令");
        when(client.gemmaCaption(data, "queued.jpg", "账户指令")).thenReturn(response);

        service.resumeInterruptedTask(27L);

        verify(tasks).requeueInterruptedPhoto(27L);
        verify(photos).findById(61L);
        verifyNoMoreInteractions(photos);
        verify(writer).saveGemmaCaption(61L, "新结果");
        var result = mapper.readTree(task.getResultJson());
        assertThat(result.path("succeeded").asInt()).isEqualTo(2);
        assertThat(result.path("failed").asInt()).isEqualTo(1);
        assertThat(result.path("failures").get(0).path("photoId").asLong()).isEqualTo(51);
        assertThat(task.getStatus()).isEqualTo(AiTask.TaskStatus.FAILED);
    }

    @Test
    void shutdownLeavesTheRunningPhotoAvailableForRecovery() throws Exception {
        var client = mock(AiServiceClient.class);
        var photos = mock(PhotoRepository.class);
        var tasks = mock(AiTaskRepository.class);
        var storage = mock(LocalStorageService.class);
        var service = new PhotoIndexingService(client, photos, tasks, mock(ProgressWebSocketHandler.class),
                storage, mock(SettingService.class), mock(IndexResultService.class), new ObjectMapper());
        var models = new AiServiceClient.ModelOverview();
        models.setModels(List.of(state("clip")));
        when(client.modelStatus()).thenReturn(models);
        var task = new AiTask();
        task.setId(28L);
        task.setType(AiTask.TaskType.INDEX);
        when(tasks.findById(28L)).thenReturn(Optional.of(task));
        var photo = new Photo();
        photo.setFilePath("active.jpg");
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(storage.downloadBytes("active.jpg")).thenAnswer(invocation -> {
            service.prepareForShutdown();
            return new byte[]{1};
        });

        service.indexPhotos(28L, List.of(1L));

        assertThat(task.getStatus()).isEqualTo(AiTask.TaskStatus.RUNNING);
        assertThat(task.getFinishedAt()).isNull();
        verify(tasks).savePhotoResult(28L, 1L, "RUNNING", null, null);
        verify(tasks, times(1)).savePhotoResult(anyLong(), anyLong(), anyString(), nullable(String.class), nullable(String.class));
        assertThat(service.isTaskActive(28L)).isFalse();
    }

    @Test
    void leavesPausedAndStoppedTasksUntouchedOnRecovery() {
        var tasks = mock(AiTaskRepository.class);
        var service = new PhotoIndexingService(mock(AiServiceClient.class), mock(PhotoRepository.class), tasks,
                mock(ProgressWebSocketHandler.class), mock(LocalStorageService.class), mock(SettingService.class),
                mock(IndexResultService.class), new ObjectMapper());
        var task = new AiTask();
        task.setId(29L);
        task.setType(AiTask.TaskType.INDEX);
        when(tasks.findById(29L)).thenReturn(Optional.of(task));

        task.setStatus(AiTask.TaskStatus.PAUSED);
        service.resumeInterruptedTask(29L);
        assertThat(task.getStatus()).isEqualTo(AiTask.TaskStatus.PAUSED);
        task.setStatus(AiTask.TaskStatus.STOPPED);
        service.resumeInterruptedTask(29L);
        assertThat(task.getStatus()).isEqualTo(AiTask.TaskStatus.STOPPED);
        verify(tasks, never()).requeueInterruptedPhoto(anyLong());
        verify(tasks, never()).save(any());
    }

    private AiServiceClient.ModelState state(String name) {
        var state = new AiServiceClient.ModelState();
        state.setName(name);
        state.setEnabled(true);
        return state;
    }
}
