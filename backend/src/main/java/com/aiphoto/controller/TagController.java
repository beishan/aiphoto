package com.aiphoto.controller;

import com.aiphoto.dto.PhotoDTO;
import com.aiphoto.dto.TagDTO;
import com.aiphoto.service.TagService;
import com.aiphoto.service.TagTranslationService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tags")
@RequiredArgsConstructor
public class TagController {

    private final TagService tagService;
    private final TagTranslationService tagTranslationService;

    @GetMapping
    public ResponseEntity<List<TagDTO>> listTags(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String sortBy) {
        return ResponseEntity.ok(tagService.listTags(search, sortBy));
    }

    @GetMapping("/page")
    public Page<TagDTO> listTagPage(@RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return tagService.loadTagPage(search, tagPage(page, size));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/translation")
    public Page<TagDTO> listEnglishTags(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size) {
        return tagService.englishTagPage(tagPage(page, size));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/translation/{id}/preview")
    public TagTranslationService.Preview translateTag(@PathVariable Long id) {
        return tagTranslationService.preview(id);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/translation/apply")
    public Map<String, Integer> applyTranslations(@RequestBody List<TagService.TranslationChange> changes) {
        return Map.of("applied", tagService.applyTranslations(changes));
    }

    private PageRequest tagPage(int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "无效的标签分页参数");
        }
        return PageRequest.of(page, size);
    }

    @PostMapping
    public ResponseEntity<TagDTO> createTag(@RequestBody Map<String, String> request) {
        String name = request.get("name");
        String color = request.get("color");
        String description = request.get("description");
        return ResponseEntity.ok(tagService.createTag(name, color, description));
    }

    @PutMapping("/{id}")
    public ResponseEntity<TagDTO> updateTag(
            @PathVariable Long id,
            @RequestBody Map<String, Object> request) {
        String name = (String) request.get("name");
        String color = (String) request.get("color");
        String description = (String) request.get("description");
        Integer sortOrder = request.get("sortOrder") != null
                ? ((Number) request.get("sortOrder")).intValue() : null;
        return ResponseEntity.ok(tagService.updateTag(id, name, color, description, sortOrder));
    }

    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteTag(@PathVariable Long id) {
        tagService.deleteTag(id);
        return ResponseEntity.noContent().build();
    }

    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/merge")
    public ResponseEntity<Void> mergeTags(@RequestBody Map<String, Long> request) {
        tagService.mergeTags(request.get("sourceId"), request.get("targetId"));
        return ResponseEntity.ok().build();
    }

    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/localization")
    public List<TagService.LocalizationPreview> previewLocalization() {
        return tagService.previewLocalization();
    }

    public record LocalizeTagsRequest(List<Long> ids) {}

    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/localization")
    public Map<String, Integer> localizeTags(@RequestBody LocalizeTagsRequest request) {
        return Map.of("applied", tagService.localizeTags(request.ids()));
    }

    // ===== Tag photos =====

    @GetMapping("/{id}/photos")
    public ResponseEntity<List<PhotoDTO>> getTagPhotos(
            @PathVariable Long id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(tagService.getPhotosByTag(id, page, size));
    }

    @GetMapping("/{id}/cover")
    public ResponseEntity<List<PhotoDTO>> getTagCoverPhotos(
            @PathVariable Long id,
            @RequestParam(defaultValue = "4") int limit) {
        return ResponseEntity.ok(tagService.getTagCoverPhotos(id, limit));
    }

    @PostMapping("/photos/{photoId}")
    public ResponseEntity<Void> addTagToPhoto(
            @PathVariable Long photoId,
            @RequestBody Map<String, Object> request) {
        if (request.get("tagId") != null) {
            Long tagId = ((Number) request.get("tagId")).longValue();
            tagService.addTagToPhoto(photoId, tagId);
        } else if (request.get("tagName") != null) {
            String tagName = (String) request.get("tagName");
            tagService.addTagToPhotoByName(photoId, tagName);
        }
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/photos/{photoId}/{tagId}")
    public ResponseEntity<Void> removeTagFromPhoto(
            @PathVariable Long photoId,
            @PathVariable Long tagId) {
        tagService.removeTagFromPhoto(photoId, tagId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/batch-add")
    public ResponseEntity<Void> batchAddTags(@RequestBody Map<String, Object> request) {
        @SuppressWarnings("unchecked")
        List<Long> photoIds = ((List<Number>) request.get("photoIds")).stream().map(Number::longValue).toList();
        Long tagId = ((Number) request.get("tagId")).longValue();
        tagService.batchAddTags(photoIds, tagId);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/batch-remove")
    public ResponseEntity<Void> batchRemoveTags(@RequestBody Map<String, Object> request) {
        @SuppressWarnings("unchecked")
        List<Long> photoIds = ((List<Number>) request.get("photoIds")).stream().map(Number::longValue).toList();
        Long tagId = ((Number) request.get("tagId")).longValue();
        tagService.batchRemoveTags(photoIds, tagId);
        return ResponseEntity.ok().build();
    }
}
