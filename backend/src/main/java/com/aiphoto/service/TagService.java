package com.aiphoto.service;

import com.aiphoto.ai.YoloCategories;
import com.aiphoto.dto.PhotoDTO;
import com.aiphoto.dto.TagDTO;
import com.aiphoto.entity.Photo;
import com.aiphoto.entity.PhotoTag;
import com.aiphoto.entity.PhotoTagId;
import com.aiphoto.entity.Tag;
import com.aiphoto.repository.PhotoRepository;
import com.aiphoto.repository.PhotoTagRepository;
import com.aiphoto.repository.TagRepository;
import com.aiphoto.storage.LocalStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class TagService {

    private final TagRepository tagRepository;
    private final PhotoTagRepository photoTagRepository;
    private final PhotoRepository photoRepository;
    private final LocalStorageService storageService;
    private final com.aiphoto.repository.PhotoTagExclusionRepository exclusions;

    // ===== Tag CRUD =====

    public List<TagDTO> listTags(String search, String sortBy) {
        List<TagDTO> dtos = loadTagPage(search, Pageable.unpaged()).getContent().stream()
                .collect(Collectors.toCollection(ArrayList::new));

        // Sort
        if ("name".equals(sortBy)) {
            dtos.sort(Comparator.comparing(TagDTO::getName, String.CASE_INSENSITIVE_ORDER));
        } else if ("count".equals(sortBy)) {
            dtos.sort(Comparator.comparing(TagDTO::getPhotoCount).reversed());
        }

        return dtos;
    }

    public Page<TagDTO> loadTagPage(String search, Pageable pageable) {
        String term = search == null ? "" : search.strip();
        var aliases = term.isEmpty() ? Set.<String>of() : YoloCategories.chineseNamesMatchingAlias(term);
        return tagRepository.findMatchingPage(term, aliases.isEmpty() ? Set.of("") : aliases, pageable)
                .map(this::withPhotoCount);
    }

    private TagDTO withPhotoCount(Tag tag) {
        TagDTO dto = toDTO(tag);
        dto.setPhotoCount((int) tagRepository.countPhotosByTagId(tag.getId()));
        return dto;
    }

    public Page<TagDTO> englishTagPage(Pageable pageable) {
        return tagRepository.findEnglishPage(pageable).map(this::withPhotoCount);
    }

    @Transactional
    public TagDTO createTag(String name, String color, String description) {
        name = validName(name);
        validateFields(color, description);
        if (tagRepository.findByName(name).isPresent()) {
            throw new RuntimeException("标签名称已存在");
        }
        Tag tag = new Tag();
        tag.setName(name);
        tag.setColor(color != null ? color : "#0a84ff");
        tag.setDescription(description);
        tag.setType(Tag.TagType.MANUAL);
        tag = tagRepository.save(tag);
        return toDTO(tag);
    }

    @Transactional
    public TagDTO updateTag(Long id, String name, String color, String description, Integer sortOrder) {
        Tag tag = tagRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("标签不存在"));

        requireManual(tag);
        validateFields(color, description);
        if (name != null) name = validName(name);
        if (name != null && !name.equals(tag.getName())) {
            if (tagRepository.findByName(name).isPresent()) {
                throw new RuntimeException("标签名称已存在");
            }
            tag.setName(name);
        }
        if (color != null) tag.setColor(color);
        if (description != null) tag.setDescription(description);
        if (sortOrder != null) tag.setSortOrder(sortOrder);

        tag = tagRepository.save(tag);
        return toDTO(tag);
    }

    @Transactional
    public void deleteTag(Long id) {
        Tag tag = tagRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("标签不存在"));
        requireManual(tag);
        // Remove all photo-tag associations
        photoTagRepository.deleteByTagId(id);
        tagRepository.deleteById(id);
    }

    @Transactional
    public void mergeTags(Long sourceId, Long targetId) {
        if (sourceId == null || targetId == null || sourceId.equals(targetId)) throw new IllegalArgumentException("请选择两个不同的人工标签");
        Tag source = tagRepository.findById(sourceId)
                .orElseThrow(() -> new RuntimeException("源标签不存在"));
        Tag target = tagRepository.findById(targetId)
                .orElseThrow(() -> new RuntimeException("目标标签不存在"));

        requireManual(source); requireManual(target);
        // Get all photo IDs for source tag
        List<PhotoTag> sourcePhotoTags = photoTagRepository.findByTagId(sourceId);
        for (PhotoTag pt : sourcePhotoTags) {
            PhotoTagId newId = new PhotoTagId();
            newId.setPhotoId(pt.getPhotoId());
            newId.setTagId(targetId);
            if (!exclusions.existsById(newId) && !photoTagRepository.existsById(newId)) {
                PhotoTag newPt = new PhotoTag();
                newPt.setPhotoId(pt.getPhotoId());
                newPt.setTagId(targetId);
                newPt.setSource(pt.getSource());
                newPt.setConfidence(pt.getConfidence());
                photoTagRepository.save(newPt);
            }
        }

        tagRepository.moveAliases(sourceId, targetId);
        // Delete source tag
        photoTagRepository.deleteByTagId(sourceId);
        tagRepository.deleteById(sourceId);
    }

    public record LocalizationPreview(Long id, String originalName, String chineseName,
            long photoCount, boolean merge) {}

    public List<LocalizationPreview> previewLocalization() {
        var tags = tagRepository.findAll();
        var existingNames = tags.stream().map(Tag::getName).collect(Collectors.toSet());
        return tags.stream()
                .filter(tag -> tag.getType() == Tag.TagType.AI && YoloCategories.chineseName(tag.getName()) != null)
                .sorted(Comparator.comparing(Tag::getId))
                .map(tag -> {
                    String chinese = YoloCategories.chineseName(tag.getName());
                    return new LocalizationPreview(tag.getId(), tag.getName(), chinese,
                            tagRepository.countPhotosByTagId(tag.getId()), !existingNames.add(chinese));
                })
                .sorted(Comparator.comparing(LocalizationPreview::originalName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @Transactional
    public int localizeTags(List<Long> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > 1000 || ids.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "请选择有效的英文 AI 标签");
        }
        int applied = 0;
        // Stable order also makes repeated aliases resolve to the same surviving tag.
        for (Tag source : tagRepository.findAllById(ids.stream().distinct().toList()).stream()
                .sorted(Comparator.comparing(Tag::getId)).toList()) {
            String chinese = YoloCategories.chineseName(source.getName());
            if (source.getType() != Tag.TagType.AI || chinese == null) continue;
            applyChineseName(source, chinese);
            applied++;
        }
        return applied;
    }

    public record TranslationChange(Long id, String originalName, String chineseName) {}

    @Transactional
    public int applyTranslations(List<TranslationChange> changes) {
        if (changes == null || changes.isEmpty() || changes.size() > 50 || changes.stream().anyMatch(change ->
                change == null || change.id() == null || !TagTranslationService.isEnglish(change.originalName())
                        || !TagTranslationService.isChinese(change.chineseName()))) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "请选择有效的英译中结果");
        }
        int applied = 0;
        for (var change : changes.stream().sorted(Comparator.comparing(TranslationChange::id)).toList()) {
            Tag source = tagRepository.findById(change.id()).orElse(null);
            if (source == null || !source.getName().equals(change.originalName())) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.CONFLICT, "源标签已变更，请刷新后重新预览");
            }
            applyChineseName(source, change.chineseName().strip());
            applied++;
        }
        return applied;
    }

    private void applyChineseName(Tag source, String chinese) {
        String originalName = source.getName();
        Tag target = tagRepository.findByName(chinese).orElse(null);
        if (target == null) {
            source.setName(chinese);
            tagRepository.saveAndFlush(source);
            tagRepository.saveAlias(originalName, source.getId());
            return;
        }
        tagRepository.lockLocalizationPhotos(source.getId(), target.getId());
        if (target.getType() != Tag.TagType.MANUAL && source.getType() == Tag.TagType.MANUAL) {
            target.setType(Tag.TagType.MANUAL);
            target.setColor(source.getColor());
            target.setDescription(source.getDescription());
            target.setSortOrder(source.getSortOrder());
        } else if (target.getType() == Tag.TagType.AI && target.getCategory() == null && source.getCategory() != null) {
            target.setCategory(source.getCategory());
        }
        tagRepository.copyExclusions(source.getId(), target.getId());
        tagRepository.mergeLocalizedLinks(source.getId(), target.getId());
        tagRepository.removeExcludedAiLinks(target.getId());
        tagRepository.moveAliases(source.getId(), target.getId());
        tagRepository.saveAlias(originalName, target.getId());
        tagRepository.delete(source);
        tagRepository.flush();
    }

    // ===== Photo-Tag Operations =====

    @Transactional
    public void addTagToPhoto(Long photoId, Long tagId) {
        photoRepository.findForIndexing(photoId).orElseThrow(() -> new IllegalArgumentException("照片不存在或已在回收站"));
        tagRepository.findById(tagId).orElseThrow(() -> new IllegalArgumentException("标签不存在"));
        PhotoTagId id = new PhotoTagId();
        id.setPhotoId(photoId);
        id.setTagId(tagId);
        exclusions.deleteById(id);
        PhotoTag pt = photoTagRepository.findById(id).orElseGet(PhotoTag::new);
        pt.setPhotoId(photoId);
        pt.setTagId(tagId);
        pt.setSource(Tag.TagType.MANUAL);
        pt.setConfidence(1.0);
        photoTagRepository.save(pt);
    }

    @Transactional
    public void addTagToPhotoByName(Long photoId, String tagName) {
        String normalized = validName(tagName);
        Tag tag = tagRepository.findByName(normalized)
                .orElseGet(() -> {
                    Tag t = new Tag();
                    t.setName(normalized);
                    t.setColor("#0a84ff");
                    t.setType(Tag.TagType.MANUAL);
                    return tagRepository.save(t);
                });
        addTagToPhoto(photoId, tag.getId());
    }

    @Transactional
    public void removeTagFromPhoto(Long photoId, Long tagId) {
        photoRepository.findForIndexing(photoId).orElseThrow(() -> new IllegalArgumentException("照片不存在或已在回收站"));
        tagRepository.findById(tagId).orElseThrow(() -> new IllegalArgumentException("标签不存在"));
        var excluded = new com.aiphoto.entity.PhotoTagExclusion();
        excluded.setPhotoId(photoId); excluded.setTagId(tagId);
        exclusions.save(excluded);
        PhotoTagId id = new PhotoTagId();
        id.setPhotoId(photoId);
        id.setTagId(tagId);
        photoTagRepository.deleteById(id);
    }

    @Transactional
    public void batchAddTags(List<Long> photoIds, Long tagId) {
        for (Long photoId : photoIds) {
            addTagToPhoto(photoId, tagId);
        }
    }

    @Transactional
    public void batchRemoveTags(List<Long> photoIds, Long tagId) {
        for (Long photoId : photoIds) {
            removeTagFromPhoto(photoId, tagId);
        }
    }

    private static String validName(String name) {
        if (name == null || name.isBlank() || name.trim().length() > 50) throw new IllegalArgumentException("标签名称需要 1—50 个字符");
        return name.trim();
    }
    private static void validateFields(String color, String description) {
        if (color != null && !color.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("颜色需使用 #RRGGBB");
        if (description != null && description.length() > 500) throw new IllegalArgumentException("标签说明不能超过 500 字符");
    }
    private static void requireManual(Tag tag) {
        if (tag.getType() != Tag.TagType.MANUAL) throw new IllegalArgumentException("AI 标签词条只读，请创建人工标签");
    }

    // ===== Tag detail with photos =====

    public List<PhotoDTO> getPhotosByTag(Long tagId, int page, int size) {
        List<Long> photoIds = photoTagRepository.findPhotoIdsByTagId(tagId);

        int start = page * size;
        int end = Math.min(start + size, photoIds.size());
        if (start >= photoIds.size()) return List.of();

        List<Long> pageIds = photoIds.subList(start, end);
        List<Photo> photos = photoRepository.findAllById(pageIds);

        // Maintain original order
        Map<Long, Photo> photoMap = photos.stream()
                .collect(Collectors.toMap(Photo::getId, p -> p));

        return pageIds.stream()
                .map(photoMap::get)
                .filter(Objects::nonNull)
                .map(this::toPhotoDTO)
                .collect(Collectors.toList());
    }

    public List<PhotoDTO> getTagCoverPhotos(Long tagId, int limit) {
        List<Long> photoIds = photoTagRepository.findPhotoIdsByTagId(tagId);
        if (photoIds.isEmpty()) return List.of();

        int end = Math.min(limit, photoIds.size());
        List<Long> coverIds = photoIds.subList(0, end);
        List<Photo> photos = photoRepository.findAllById(coverIds);

        Map<Long, Photo> photoMap = photos.stream()
                .collect(Collectors.toMap(Photo::getId, p -> p));

        return coverIds.stream()
                .map(photoMap::get)
                .filter(Objects::nonNull)
                .map(this::toPhotoDTO)
                .collect(Collectors.toList());
    }

    private TagDTO toDTO(Tag tag) {
        TagDTO dto = new TagDTO();
        dto.setId(tag.getId());
        dto.setName(tag.getName());
        dto.setColor(tag.getColor());
        dto.setType(tag.getType().name());
        dto.setCategory(tag.getCategory());
        dto.setDescription(tag.getDescription());
        dto.setSortOrder(tag.getSortOrder());
        dto.setCreatedAt(tag.getCreatedAt());
        return dto;
    }

    private PhotoDTO toPhotoDTO(Photo photo) {
        PhotoDTO dto = new PhotoDTO();
        dto.setId(photo.getId());
        dto.setFilePath(photo.getFilePath());
        dto.setExifDate(photo.getExifDate());
        dto.setGpsLat(photo.getGpsLat());
        dto.setGpsLng(photo.getGpsLng());
        dto.setRating(photo.getRating());
        dto.setNote(photo.getNote());
        dto.setAiCaption(photo.getAiCaption());
        dto.setWidth(photo.getWidth());
        dto.setHeight(photo.getHeight());
        dto.setFileSize(photo.getFileSize());
        dto.setMediaType(photo.getMediaType().name());
        dto.setFavorite(photo.getFavorite());
        dto.setLikeCount(photo.getLikeCount());
        dto.setInTimeline(photo.getInTimeline());
        dto.setOriginalFilename(photo.getOriginalFilename());
        dto.setCreatedAt(photo.getCreatedAt());
        dto.setSourceFolderId(photo.getSourceFolderId());

        try {
            String thumbExt = isWebPFilename(photo.getOriginalFilename()) ? "webp" : "jpg";
            dto.setThumbnailUrl(storageService.getThumbnailUrl(photo.getFileHashMd5() + "/thumb." + thumbExt));
            dto.setOriginalUrl(storageService.getPhotoUrl(photo.getFilePath()));
        } catch (Exception e) {
            log.warn("Failed to generate URL for photo {}", photo.getId());
        }
        return dto;
    }

    private boolean isWebPFilename(String filename) {
        return filename != null && filename.toLowerCase().endsWith(".webp");
    }
}
