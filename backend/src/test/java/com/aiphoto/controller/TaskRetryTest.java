package com.aiphoto.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.aiphoto.async.PhotoIndexingService;
import com.aiphoto.entity.AiTask;
import com.aiphoto.entity.Photo;
import com.aiphoto.entity.User;
import com.aiphoto.repository.AiTaskRepository;
import com.aiphoto.repository.PhotoRepository;
import com.aiphoto.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

class TaskRetryTest {
    @Test
    void retryRetainsBatchDetailedModels() throws Exception {
        var tasks = mock(AiTaskRepository.class);
        var indexing = mock(PhotoIndexingService.class);
        var users = mock(UserRepository.class);
        var photos = mock(PhotoRepository.class);
        var auth = mock(Authentication.class);
        var mapper = new ObjectMapper();
        var old = new AiTask();
        old.setType(AiTask.TaskType.INDEX);
        old.setStatus(AiTask.TaskStatus.COMPLETED);
        old.setPhotoIdsJson("[8]");
        old.setRequestJson(mapper.writeValueAsString(new PhotoController.IndexSelectedRequest(
                List.of(8L), false, false, null, List.of("qwen_abliterated", "gemma_caption"))));
        var user = new User();
        user.setId(3L);
        when(tasks.findById(4L)).thenReturn(Optional.of(old));
        when(auth.getName()).thenReturn("alice");
        when(users.findByUsername("alice")).thenReturn(Optional.of(user));
        when(photos.findAllById(List.of(8L))).thenReturn(List.of(new Photo()));
        when(tasks.save(any(AiTask.class))).thenAnswer(call -> {
            AiTask task = call.getArgument(0);
            task.setId(5L);
            return task;
        });

        new TaskController(tasks, indexing, users, photos, mapper).retry(4L, auth);

        verify(indexing).indexPhotosWithModels(5L, List.of(8L), 3L, false,
                List.of("qwen_abliterated", "gemma_caption"));
    }

    @Test
    void retryCreatesNewTaskWithOriginalSelectedStages() throws Exception {
        var tasks = mock(AiTaskRepository.class);
        var indexing = mock(PhotoIndexingService.class);
        var users = mock(UserRepository.class);
        var photos = mock(PhotoRepository.class);
        var auth = mock(Authentication.class);
        var mapper = new ObjectMapper();
        var old = new AiTask();
        old.setId(4L);
        old.setType(AiTask.TaskType.INDEX);
        old.setStatus(AiTask.TaskStatus.FAILED);
        old.setPhotoIdsJson("[8]");
        old.setRequestJson(mapper.writeValueAsString(new PhotoController.IndexSelectedRequest(
                List.of(8L), false, false, List.of("qwen_caption", "qwen_abliterated"))));
        var user = new User();
        user.setId(3L);
        when(tasks.findById(4L)).thenReturn(Optional.of(old));
        when(auth.getName()).thenReturn("alice");
        when(users.findByUsername("alice")).thenReturn(Optional.of(user));
        when(photos.findAllById(List.of(8L))).thenReturn(List.of(new Photo()));
        when(tasks.save(any(AiTask.class))).thenAnswer(call -> {
            AiTask task = call.getArgument(0);
            task.setId(5L);
            return task;
        });

        var result = new TaskController(tasks, indexing, users, photos, mapper).retry(4L, auth);

        assertEquals(5L, result.get("taskId"));
        verify(indexing).indexSelectedStages(5L, List.of(8L), 3L, List.of("qwen_caption", "qwen_abliterated"));
        assertEquals(AiTask.TaskStatus.FAILED, old.getStatus());
    }
}
