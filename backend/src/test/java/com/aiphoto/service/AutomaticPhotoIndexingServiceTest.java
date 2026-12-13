package com.aiphoto.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.aiphoto.async.PhotoIndexingService;
import com.aiphoto.entity.AiTask;
import com.aiphoto.entity.Photo;
import com.aiphoto.repository.AiTaskRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class AutomaticPhotoIndexingServiceTest {
    private final SettingService settings = mock(SettingService.class);
    private final AiTaskRepository tasks = mock(AiTaskRepository.class);
    private final PhotoIndexingService indexing = mock(PhotoIndexingService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final AutomaticPhotoIndexingService service =
            new AutomaticPhotoIndexingService(settings, tasks, indexing, mapper);

    @Test
    void snapshotsOwnerSelectionAndStartsAfterCommit() throws Exception {
        when(settings.getSetting(7L, "ai_automatic_index_stages"))
                .thenReturn("[\"insightface\",\"unknown\",\"insightface\"]");
        stubTaskSave();
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.schedule(photo());
            var saved = ArgumentCaptor.forClass(AiTask.class);
            verify(tasks).save(saved.capture());
            var request = mapper.readTree(saved.getValue().getRequestJson());
            assertEquals(7L, saved.getValue().getIndexUserId());
            assertTrue(request.path("automatic").asBoolean());
            assertEquals(mapper.valueToTree(List.of("insightface")), request.path("stages"));
            verifyNoInteractions(indexing);
            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);
            verify(indexing).indexSelectedStages(3L, List.of(2L), 7L, List.of("insightface"));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void emptySelectionSkipsTasks() {
        when(settings.getSetting(7L, "ai_automatic_index_stages")).thenReturn("[]");
        service.schedule(photo());
        verifyNoInteractions(tasks, indexing);
    }

    @Test
    void missingPreferenceUsesStandardStages() {
        stubTaskSave();
        service.schedule(photo());
        verify(indexing).indexSelectedStages(3L, List.of(2L), 7L,
                List.of("clip", "clip_large", "insightface", "yolo", "ocr", "blip_base", "translation"));
    }

    private void stubTaskSave() {
        when(tasks.save(any(AiTask.class))).thenAnswer(invocation -> {
            AiTask task = invocation.getArgument(0);
            task.setId(3L);
            return task;
        });
    }

    private Photo photo() {
        Photo photo = new Photo();
        photo.setId(2L);
        photo.setAiOwnerId(7L);
        return photo;
    }
}
