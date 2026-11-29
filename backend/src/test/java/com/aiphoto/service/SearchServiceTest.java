package com.aiphoto.service;

import com.aiphoto.ai.AiServiceClient;
import com.aiphoto.dto.SearchRequest;
import com.aiphoto.repository.PhotoRepository;
import com.aiphoto.repository.PhotoTagRepository;
import com.aiphoto.storage.LocalStorageService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.Collections;
import java.util.List;
import org.springframework.web.server.ResponseStatusException;

class SearchServiceTest {
  @Test
  void semanticSearchUsesBaseModelWhenLargeIndexIsEmpty() {
    var photos = mock(PhotoRepository.class);
    var ai = mock(AiServiceClient.class);
    var settings = mock(SettingService.class);
    var large = new AiServiceClient.ModelState();
    large.setName("clip_large");
    large.setEnabled(true);
    var base = new AiServiceClient.ModelState();
    base.setName("clip");
    base.setEnabled(true);
    var overview = new AiServiceClient.ModelOverview();
    overview.setModels(List.of(large, base));
    var embedding = new AiServiceClient.EmbeddingResponse();
    embedding.setEmbedding(Collections.nCopies(512, 0.01f));
    when(ai.modelStatus()).thenReturn(overview);
    when(photos.hasSemanticLargeIndex()).thenReturn(false);
    when(photos.hasSemanticBaseIndex()).thenReturn(true);
    when(ai.embedText("猫", "clip")).thenReturn(embedding);
    when(photos.findByVectorSimilarity(anyString(), anyDouble(), eq(200))).thenReturn(List.of());
    var service = new SearchService(photos, mock(PhotoTagRepository.class), mock(LocalStorageService.class), ai, settings);
    var request = new SearchRequest();
    request.setQuery("猫");
    request.setType("semantic");

    assertTrue(service.search(request, 1L).isEmpty());
    verify(ai).embedText("猫", "clip");
    verify(photos).findByVectorSimilarity(anyString(), doubleThat(value -> Math.abs(value - 0.75) < 0.0001), eq(200));
  }

  @Test
  void semanticSearchExplainsMissingIndex() {
    var photos = mock(PhotoRepository.class);
    var ai = mock(AiServiceClient.class);
    var state = new AiServiceClient.ModelState();
    state.setName("clip");
    state.setEnabled(true);
    var overview = new AiServiceClient.ModelOverview();
    overview.setModels(List.of(state));
    when(ai.modelStatus()).thenReturn(overview);
    var service = new SearchService(photos, mock(PhotoTagRepository.class), mock(LocalStorageService.class), ai, mock(SettingService.class));
    var request = new SearchRequest();
    request.setQuery("猫");
    request.setType("semantic");

    var error = assertThrows(ResponseStatusException.class, () -> service.search(request, 1L));
    assertTrue(error.getReason().contains("补建"));
    verify(ai, never()).embedText(anyString(), anyString());
  }

  @Test
  void filtersUseDatabasePaginationWithoutLoadingLibraryOrTagIds() {
    PhotoRepository photos = mock(PhotoRepository.class);
    PhotoTagRepository tags = mock(PhotoTagRepository.class);
    when(photos.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());
    SearchService service = new SearchService(photos, tags, mock(LocalStorageService.class), mock(AiServiceClient.class), mock(SettingService.class));
    SearchRequest request = new SearchRequest();
    request.setTagId(5L);
    request.setPage(100);
    request.setSize(5000);
    assertTrue(service.search(request, 1L).isEmpty());
    verify(photos).findAll(any(Specification.class), argThat((Pageable page) -> page.getPageNumber() == 100 && page.getPageSize() == 200));
    verify(photos, never()).findAll();
    verifyNoInteractions(tags);
  }
}
