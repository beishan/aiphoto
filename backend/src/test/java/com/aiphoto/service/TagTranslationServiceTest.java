package com.aiphoto.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.aiphoto.ai.AiServiceClient;
import com.aiphoto.entity.Tag;
import com.aiphoto.repository.TagRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class TagTranslationServiceTest {
    private final TagRepository tags = mock(TagRepository.class);
    private final AiServiceClient ai = mock(AiServiceClient.class);
    private final TagTranslationService translation = new TagTranslationService(tags, ai);

    @Test
    void fixedVocabularyWorksWithoutTheModelAndShowsMerge() {
        var existing = saveMockTag("床");
        when(tags.findByName("床")).thenReturn(Optional.of(existing));
        saveMockTag("bed");

        assertThat(translation.preview(1L)).isEqualTo(
                new TagTranslationService.Preview(1L, "bed", "床", true));
        verifyNoInteractions(ai);
    }

    @Test
    void unknownEnglishTagsUseLocalTranslationAndRequireChineseOutput() {
        saveMockTag("Window seat");
        when(ai.translateCaption("Window seat")).thenReturn(" 窗边座位 ", "Window seat");
        assertThat(translation.preview(1L).chineseName()).isEqualTo("窗边座位");
        assertThatThrownBy(() -> translation.preview(1L))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("未生成有效的中文标签");
    }

    private Tag saveMockTag(String name) {
        var tag = new Tag();
        tag.setId(1L);
        tag.setName(name);
        when(tags.findById(1L)).thenReturn(Optional.of(tag));
        return tag;
    }
}
