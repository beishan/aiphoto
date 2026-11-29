package com.aiphoto.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aiphoto.ai.AiServiceClient;
import com.aiphoto.async.IndexResultService;
import com.aiphoto.entity.Photo;
import com.aiphoto.repository.PhotoRepository;
import com.aiphoto.storage.LocalStorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PhotoChatServiceTest {
    @Test
    void exposesAiServiceErrorDuringModelTest() throws Exception {
        var photos = mock(PhotoRepository.class);
        var storage = mock(LocalStorageService.class);
        var ai = mock(AiServiceClient.class);
        var photo = new Photo();
        photo.setFilePath("photo.jpg");
        photo.setOriginalFilename("photo.jpg");
        var state = new AiServiceClient.ModelState();
        state.setName("qwen_caption");
        state.setEnabled(true);
        var overview = new AiServiceClient.ModelOverview();
        overview.setModels(List.of(state));
        byte[] bytes = {1};
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(storage.downloadBytes("photo.jpg")).thenReturn(bytes);
        when(ai.modelStatus()).thenReturn(overview);
        var error = org.springframework.web.client.HttpServerErrorException.create(
                org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR, "error",
                org.springframework.http.HttpHeaders.EMPTY,
                "{\"detail\":\"GPU memory exhausted\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                java.nio.charset.StandardCharsets.UTF_8);
        when(ai.detailedCaption(bytes, "photo.jpg", "describe")).thenThrow(error);
        var service = new PhotoChatService(photos, storage, ai, mock(IndexResultService.class), new ObjectMapper());

        var failure = org.junit.jupiter.api.Assertions.assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> service.testCaption(1L, "qwen_caption", "describe"));
        assertEquals("GPU memory exhausted", failure.getReason());
    }

    @Test
    void testsObjectDetectionWithoutModifyingPhoto() throws Exception {
        var photos = mock(PhotoRepository.class);
        var storage = mock(LocalStorageService.class);
        var ai = mock(AiServiceClient.class);
        var results = mock(IndexResultService.class);
        var photo = new Photo();
        photo.setFilePath("photo.jpg");
        photo.setOriginalFilename("photo.jpg");
        var state = new AiServiceClient.ModelState();
        state.setName("yolo");
        state.setEnabled(true);
        var overview = new AiServiceClient.ModelOverview();
        overview.setModels(List.of(state));
        var detected = new AiServiceClient.ClassifyResponse();
        var tag = new AiServiceClient.ClassifyResponse.TagResult();
        tag.setName("person");
        tag.setConfidence(0.9);
        detected.setTags(List.of(tag));
        byte[] bytes = {1};
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(storage.downloadBytes("photo.jpg")).thenReturn(bytes);
        when(ai.modelStatus()).thenReturn(overview);
        when(ai.classify(bytes, "photo.jpg")).thenReturn(detected);
        var service = new PhotoChatService(photos, storage, ai, results, new ObjectMapper());

        org.junit.jupiter.api.Assertions.assertTrue(service.testCaption(1L, "yolo", "").contains("person"));
        org.mockito.Mockito.verifyNoInteractions(results);
    }

    @Test
    void testsBlipWithCustomOrDefaultPrompt() throws Exception {
        var photos = mock(PhotoRepository.class);
        var storage = mock(LocalStorageService.class);
        var ai = mock(AiServiceClient.class);
        var results = mock(IndexResultService.class);
        var photo = new Photo();
        photo.setFilePath("photo.jpg");
        photo.setOriginalFilename("photo.jpg");
        var state = new AiServiceClient.ModelState();
        state.setName("blip");
        state.setEnabled(true);
        var overview = new AiServiceClient.ModelOverview();
        overview.setModels(List.of(state));
        var answer = new AiServiceClient.CaptionResponse();
        answer.setCaption("a person");
        byte[] bytes = {1};
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(storage.downloadBytes("photo.jpg")).thenReturn(bytes);
        when(ai.modelStatus()).thenReturn(overview);
        when(ai.caption(bytes, "photo.jpg", "Describe the clothes")).thenReturn(answer);
        when(ai.caption(bytes, "photo.jpg", "")).thenReturn(answer);
        var service = new PhotoChatService(photos, storage, ai, results, new ObjectMapper());

        assertEquals("a person", service.testCaption(1L, "blip", "Describe the clothes"));
        assertEquals("a person", service.testCaption(1L, "blip", ""));
        verify(ai).caption(bytes, "photo.jpg", "Describe the clothes");
        verify(ai).caption(bytes, "photo.jpg", "");
        org.mockito.Mockito.verifyNoInteractions(results);
    }

    @Test
    void promptTestUsesGemmaWithTheSelectedPrompt() throws Exception {
        var photos = mock(PhotoRepository.class);
        var storage = mock(LocalStorageService.class);
        var ai = mock(AiServiceClient.class);
        var results = mock(IndexResultService.class);
        var photo = new Photo();
        photo.setFilePath("photo.jpg");
        photo.setOriginalFilename("photo.jpg");
        var state = new AiServiceClient.ModelState();
        state.setName("gemma_caption");
        state.setEnabled(true);
        var overview = new AiServiceClient.ModelOverview();
        overview.setModels(List.of(state));
        var answer = new AiServiceClient.CaptionResponse();
        answer.setCaption("Gemma 测试描述");
        byte[] bytes = {1};
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(storage.downloadBytes("photo.jpg")).thenReturn(bytes);
        when(ai.modelStatus()).thenReturn(overview);
        when(ai.gemmaCaption(bytes, "photo.jpg", "描述衣着")).thenReturn(answer);
        var service = new PhotoChatService(photos, storage, ai, results, new ObjectMapper());

        assertEquals("Gemma 测试描述", service.testCaption(1L, "gemma_caption", "描述衣着"));
        org.mockito.Mockito.verifyNoInteractions(results);
    }

    @Test
    void testsChosenModelAndPromptWithoutSavingDescription() throws Exception {
        var photos = mock(PhotoRepository.class);
        var storage = mock(LocalStorageService.class);
        var ai = mock(AiServiceClient.class);
        var results = mock(IndexResultService.class);
        var photo = new Photo();
        photo.setFilePath("photo.jpg");
        photo.setOriginalFilename("photo.jpg");
        var state = new AiServiceClient.ModelState();
        state.setName("qwen_abliterated");
        state.setEnabled(true);
        var overview = new AiServiceClient.ModelOverview();
        overview.setModels(List.of(state));
        var answer = new AiServiceClient.CaptionResponse();
        answer.setCaption("测试描述");
        byte[] bytes = {1};
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(storage.downloadBytes("photo.jpg")).thenReturn(bytes);
        when(ai.modelStatus()).thenReturn(overview);
        when(ai.communityCaption(bytes, "photo.jpg", "描述姿势")).thenReturn(answer);
        var service = new PhotoChatService(photos, storage, ai, results, new ObjectMapper());

        assertEquals("测试描述", service.testCaption(1L, "qwen_abliterated", "描述姿势"));
        verify(ai).communityCaption(bytes, "photo.jpg", "描述姿势");
        org.mockito.Mockito.verifyNoInteractions(results);
    }

    @Test
    void routesSelectedModelAndSavesItsOwnCaption() throws Exception {
        var photos = mock(PhotoRepository.class);
        var storage = mock(LocalStorageService.class);
        var ai = mock(AiServiceClient.class);
        var results = mock(IndexResultService.class);
        var photo = new Photo();
        photo.setFilePath("photo.jpg");
        photo.setOriginalFilename("photo.jpg");
        var state = new AiServiceClient.ModelState();
        state.setName("gemma_caption");
        state.setEnabled(true);
        var overview = new AiServiceClient.ModelOverview();
        overview.setModels(List.of(state));
        var answer = new AiServiceClient.CaptionResponse();
        answer.setCaption("人物穿着白色上衣");
        byte[] bytes = {1};
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(storage.downloadBytes("photo.jpg")).thenReturn(bytes);
        when(ai.modelStatus()).thenReturn(overview);
        when(ai.captionChat(eq(bytes), eq("photo.jpg"), any(), eq("gemma_caption"))).thenReturn(answer);
        var service = new PhotoChatService(photos, storage, ai, results, new ObjectMapper());
        var messages = List.of(new PhotoChatService.Message("user", "衣服是什么颜色？"));

        assertEquals(answer.getCaption(), service.chat(1L, messages, "gemma_caption"));
        verify(ai).captionChat(bytes, "photo.jpg", new ObjectMapper().writeValueAsString(messages), "gemma_caption");
        org.mockito.Mockito.verifyNoInteractions(results);
        service.saveCaption(1L, answer.getCaption(), "gemma_caption");
        verify(results).saveGemmaCaption(1L, answer.getCaption());
    }

    @Test
    void passesPhotoAndConversationAndSavesOnlyWhenRequested() throws Exception {
        var photos = mock(PhotoRepository.class);
        var storage = mock(LocalStorageService.class);
        var ai = mock(AiServiceClient.class);
        var results = mock(IndexResultService.class);
        var photo = new Photo();
        photo.setFilePath("photo.jpg");
        photo.setOriginalFilename("photo.jpg");
        var state = new AiServiceClient.ModelState();
        state.setName("qwen_caption");
        state.setEnabled(true);
        var overview = new AiServiceClient.ModelOverview();
        overview.setModels(List.of(state));
        var answer = new AiServiceClient.CaptionResponse();
        answer.setCaption("人物穿着白色上衣");
        byte[] bytes = {1};
        when(photos.findById(1L)).thenReturn(Optional.of(photo));
        when(storage.downloadBytes("photo.jpg")).thenReturn(bytes);
        when(ai.modelStatus()).thenReturn(overview);
        when(ai.captionChat(eq(bytes), eq("photo.jpg"), any())).thenReturn(answer);
        var service = new PhotoChatService(photos, storage, ai, results, new ObjectMapper());
        var messages = List.of(new PhotoChatService.Message("assistant", "人物坐在沙发上"),
                new PhotoChatService.Message("user", "衣服是什么颜色？"));

        assertEquals("人物穿着白色上衣", service.chat(1L, messages));
        verify(ai).captionChat(bytes, "photo.jpg", new ObjectMapper().writeValueAsString(messages));
        org.mockito.Mockito.verifyNoInteractions(results);
        service.saveCaption(1L, answer.getCaption());
        verify(results).saveDetailedCaption(1L, "人物穿着白色上衣", true);
    }
}
