package com.aiphoto.async;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.aiphoto.ai.AiServiceClient;
import com.aiphoto.entity.*;
import com.aiphoto.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class IndexResultServiceTest {
    @Test
    void localizesYoloTagsAndHonorsAnExcludedLegacyAlias() {
        var photos = mock(PhotoRepository.class);
        var tags = mock(TagRepository.class);
        var links = mock(PhotoTagRepository.class);
        var exclusions = mock(PhotoTagExclusionRepository.class);
        var photo = new Photo();
        var bed = new Tag();
        bed.setId(9L);
        when(photos.findForIndexing(1L)).thenReturn(Optional.of(photo));
        when(tags.findByName("床")).thenReturn(Optional.of(bed));
        when(exclusions.hasLegacyAiExclusion(1L, "person")).thenReturn(true);
        var writer = new IndexResultService(photos, mock(FaceClusterRepository.class), mock(PersonRepository.class),
                tags, links, mock(CategoryRepository.class), new ObjectMapper(), exclusions);
        var response = new AiServiceClient.ClassifyResponse();
        var person = new AiServiceClient.ClassifyResponse.TagResult();
        person.setName("person");
        var bedDetection = new AiServiceClient.ClassifyResponse.TagResult();
        bedDetection.setName("BED");
        bedDetection.setConfidence(0.9);
        response.setTags(List.of(person, bedDetection));

        writer.saveTags(1L, response);

        verify(tags).createAiIfMissing("床");
        verify(tags, never()).createAiIfMissing("人物");
        verify(links).save(argThat(link -> link.getTagId().equals(9L) && link.getConfidence().equals(0.9)));
        assertThat(photo.isTagsIndexed()).isTrue();
    }

    @Test
    void savesStructuredGemmaResultAndRespectsRemovedTags() {
        var photos = mock(PhotoRepository.class);
        var tags = mock(TagRepository.class);
        var links = mock(PhotoTagRepository.class);
        var exclusions = mock(PhotoTagExclusionRepository.class);
        var photo = new Photo();
        var tag = new Tag();
        tag.setId(3L);
        when(photos.findForIndexing(1L)).thenReturn(Optional.of(photo));
        when(tags.findByName("沙发")).thenReturn(Optional.of(tag));
        var writer = new IndexResultService(photos, mock(FaceClusterRepository.class), mock(PersonRepository.class),
                tags, links, mock(CategoryRepository.class), new ObjectMapper(), exclusions);
        String raw = "```json\n{\"tags\":[\"couch\",\"沙发\"],\"summary\":\"坐在沙发上\",\"behavior\":\"坐着\",\"description\":\"一个人坐在沙发上。\"}\n```";
        writer.saveGemmaCaption(1L, raw);
        assertThat(photo.getDetailedCaptionGemma()).isEqualTo(raw);
        assertThat(photo.getGemmaSummary()).isEqualTo("坐在沙发上");
        assertThat(photo.getGemmaBehavior()).isEqualTo("坐着");
        assertThat(photo.getGemmaDescription()).isEqualTo("一个人坐在沙发上。");
        assertThat(photo.getGemmaParseStatus()).isEqualTo("OK");
        verify(links).save(argThat(link -> link.getPhotoId().equals(1L) && link.getTagId().equals(3L)
                && link.getSource() == Tag.TagType.AI));

        when(exclusions.existsById(any())).thenReturn(true);
        writer.saveGemmaCaption(1L, raw);
        verify(links, times(1)).save(any());
    }

    @Test
    void keepsTruncatedGemmaOutputWithoutAddingTags() {
        var photos = mock(PhotoRepository.class);
        var tags = mock(TagRepository.class);
        var photo = new Photo();
        photo.setGemmaSummary("旧结果");
        when(photos.findForIndexing(1L)).thenReturn(Optional.of(photo));
        var writer = new IndexResultService(photos, mock(FaceClusterRepository.class), mock(PersonRepository.class),
                tags, mock(PhotoTagRepository.class), mock(CategoryRepository.class), new ObjectMapper(), mock(PhotoTagExclusionRepository.class));
        writer.saveGemmaCaption(1L, "{\"tags\":[\"沙发\"],\"description\":\"截断");
        assertThat(photo.getDetailedCaptionGemma()).contains("截断");
        assertThat(photo.getGemmaParseStatus()).isEqualTo("INVALID");
        assertThat(photo.getGemmaSummary()).isNull();
        verifyNoInteractions(tags);
    }

    @Test
    void preservesExistingFacesAndDoesNotIncrementCountsOnRetry() {
        PhotoRepository photos = mock(PhotoRepository.class);
        FaceClusterRepository faces = mock(FaceClusterRepository.class);
        PersonRepository people = mock(PersonRepository.class);
        Photo photo = new Photo();
        photo.setId(1L);
        FaceCluster existing = new FaceCluster();
        Person person = new Person();
        person.setId(2L);
        existing.setPerson(person);
        when(photos.findForIndexing(1L)).thenReturn(Optional.of(photo));
        when(faces.findByPhoto(photo)).thenReturn(List.of(existing));
        var writer = new IndexResultService(photos, faces, people, mock(TagRepository.class),
                mock(PhotoTagRepository.class), mock(CategoryRepository.class), new ObjectMapper(), mock(PhotoTagExclusionRepository.class));
        var response = new AiServiceClient.FaceDetectionResponse();
        response.setFaces(List.of());
        writer.saveFaces(1L, response, 0.5);
        writer.saveFaces(1L, response, 0.5);
        assertThat(photo.isFacesIndexed()).isTrue();
        verify(faces, never()).saveAndFlush(org.mockito.ArgumentMatchers.any());
        verify(people, times(1)).refreshPhotoCount(2L);
    }

    @Test
    void rejectsInvalidVectorsBeforePersisting() {
        assertThatThrownBy(() -> IndexResultService.vector(List.of(1f, 2f)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IndexResultService.vector(java.util.Collections.nCopies(512, 0f)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IndexResultService.vector(java.util.Collections.nCopies(512, Float.NaN)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
