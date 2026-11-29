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
