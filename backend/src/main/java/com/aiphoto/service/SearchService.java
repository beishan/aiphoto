package com.aiphoto.service;

import com.aiphoto.ai.AiServiceClient;
import com.aiphoto.ai.YoloCategories;
import com.aiphoto.ai.AiThresholds;
import com.aiphoto.dto.PhotoDTO;
import com.aiphoto.dto.SearchRequest;
import com.aiphoto.entity.Photo;
import com.aiphoto.repository.PhotoRepository;
import com.aiphoto.repository.PhotoTagRepository;
import com.aiphoto.storage.LocalStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Service
@RequiredArgsConstructor
public class SearchService {

    private final PhotoRepository photoRepository;
    private final PhotoTagRepository photoTagRepository;
    private final LocalStorageService storageService;
    private final AiServiceClient aiServiceClient;
    private final SettingService settingService;

    public Page<PhotoDTO> search(SearchRequest request, Long userId) {
        PageRequest pageRequest = PageRequest.of(Math.max(0, request.getPage()), Math.clamp(request.getSize(), 1, 200));

        // Check if there are filter conditions
        boolean hasFilters = request.getTagId() != null
                || request.getMinRating() != null
                || request.getMaxRating() != null
                || request.getHasDescription() != null
                || request.getInTimeline() != null
                || request.getFolderId() != null
                || request.getFileType() != null
                || request.getStartDate() != null
                || request.getEndDate() != null
                || request.getPersonId() != null;

        // If no query and has filters, use filtered search
        if ((request.getQuery() == null || request.getQuery().isBlank()) && hasFilters) {
            return filteredSearch(request, pageRequest);
        }

        // If has query, use text or semantic search, then apply filters
        if ("semantic".equals(request.getType()) && request.getQuery() != null && !request.getQuery().isBlank()) {
            String thresholdStr = settingService.getSetting(userId, "ai_search_similarity_threshold");
            String thresholdValue = request.getMinSimilarity() == null ? thresholdStr : request.getMinSimilarity().toString();
            double threshold = AiThresholds.distance(AiThresholds.similarity(thresholdValue, 0.25));
            return semanticSearch(request, threshold, pageRequest, hasFilters);
        } else if (request.getQuery() != null && !request.getQuery().isBlank()) {
            return fullTextSearch(request, pageRequest, hasFilters);
        } else {
            // No query and no filters - return all
            return filteredSearch(request, pageRequest);
        }
    }

    private Page<PhotoDTO> fullTextSearch(SearchRequest request, PageRequest pageRequest, boolean hasFilters) {
        String query = request.getQuery();
        List<Photo> results = photoRepository.fullTextSearch(query, YoloCategories.chineseName(query),
                PageRequest.of(0, 1000)).getContent();
        List<Photo> filtered = applyFilters(results, request);
        return paginate(filtered, pageRequest);
    }

    private Page<PhotoDTO> semanticSearch(SearchRequest request, Double threshold, PageRequest pageRequest, boolean hasFilters) {
        log.info("Semantic search for: {} (threshold: {})", request.getQuery(), threshold);

        String searchQuery = request.getQuery().trim();

        AiServiceClient.ModelOverview states;
        try {
            states = aiServiceClient.modelStatus();
        } catch (Exception exception) {
            log.warn("Cannot read semantic model status", exception);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "无法连接 AI 服务，请检查服务状态", exception);
        }
        boolean largeAvailable = states.enabled("clip_large") && photoRepository.hasSemanticLargeIndex();
        boolean baseAvailable = states.enabled("clip") && photoRepository.hasSemanticBaseIndex();
        if (!largeAvailable && !baseAvailable) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "没有可用的照片语义索引，请启用 Chinese-CLIP 并在 AI 索引中补建");
        }
        AiServiceClient.EmbeddingResponse resp;
        try {
            resp = aiServiceClient.embedText(searchQuery, largeAvailable ? "clip_large" : "clip");
        } catch (Exception exception) {
            log.warn("Semantic search model failed", exception);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "语义模型调用失败，请检查模型状态和 AI 服务日志", exception);
        }
        if (resp == null || resp.getEmbedding() == null
                || resp.getEmbedding().size() != (largeAvailable ? 768 : 512)
                || resp.getEmbedding().stream().anyMatch(value -> value == null || !Float.isFinite(value))) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "语义模型返回的向量无效");
        }
        String vectorStr = vectorToString(resp.getEmbedding());
        boolean large = resp.getEmbedding().size() == 768;
        List<Photo> results = large ? photoRepository.findByLargeVectorSimilarity(vectorStr, threshold, 200)
                : photoRepository.findByVectorSimilarity(vectorStr, threshold, 200);

        if (hasFilters) {
            results = applyFilters(results, request);
        }

        return paginate(results, pageRequest);
    }

    private Page<PhotoDTO> filteredSearch(SearchRequest request, PageRequest pageRequest) {
        return photoRepository.findAll(PhotoSearchSpecification.from(request), pageRequest).map(this::toDTO);
    }

    private List<Photo> applyFilters(List<Photo> photos, SearchRequest request) {
        Stream<Photo> stream = photos.stream();

        // Date range filter
        if (request.getStartDate() != null && !request.getStartDate().isBlank()) {
            try {
                LocalDateTime start = java.sql.Timestamp.valueOf(request.getStartDate() + " 00:00:00").toLocalDateTime();
                stream = stream.filter(p -> p.getExifDate() != null && !p.getExifDate().isBefore(start));
            } catch (Exception e) {
                log.warn("Invalid startDate: {}", request.getStartDate());
            }
        }
        if (request.getEndDate() != null && !request.getEndDate().isBlank()) {
            try {
                LocalDateTime end = java.sql.Timestamp.valueOf(request.getEndDate() + " 23:59:59").toLocalDateTime();
                stream = stream.filter(p -> p.getExifDate() != null && !p.getExifDate().isAfter(end));
            } catch (Exception e) {
                log.warn("Invalid endDate: {}", request.getEndDate());
            }
        }

        // Rating filter
        if (request.getMinRating() != null) {
            stream = stream.filter(p -> p.getRating() != null && p.getRating() >= request.getMinRating());
        }
        if (request.getMaxRating() != null) {
            stream = stream.filter(p -> p.getRating() != null && p.getRating() <= request.getMaxRating());
        }

        // Has description filter
        if (request.getHasDescription() != null) {
            if (request.getHasDescription()) {
                stream = stream.filter(p -> p.getNote() != null && !p.getNote().isBlank());
            } else {
                stream = stream.filter(p -> p.getNote() == null || p.getNote().isBlank());
            }
        }

        // In timeline filter
        if (request.getInTimeline() != null) {
            stream = stream.filter(p -> p.getInTimeline() != null && p.getInTimeline().equals(request.getInTimeline()));
        }

        // File type filter
        if (request.getFileType() != null && !request.getFileType().isBlank()) {
            stream = stream.filter(p -> p.getMediaType() != null && p.getMediaType().name().equals(request.getFileType()));
        }

        // Folder filter
        if (request.getFolderId() != null) {
            stream = stream.filter(p -> request.getFolderId().equals(p.getSourceFolderId()));
        }

        // Tag filter
        if (request.getTagId() != null) {
            List<Long> tagPhotoIds = photoTagRepository.findPhotoIdsByTagId(request.getTagId());
            Set<Long> tagPhotoIdSet = new HashSet<>(tagPhotoIds);
            stream = stream.filter(p -> tagPhotoIdSet.contains(p.getId()));
        }

        return stream.collect(Collectors.toList());
    }

    private Page<PhotoDTO> paginate(List<Photo> photos, PageRequest pageRequest) {
        int start = (int) pageRequest.getOffset();
        int end = Math.min(start + pageRequest.getPageSize(), photos.size());
        if (start >= photos.size()) {
            return new PageImpl<>(List.of(), pageRequest, photos.size());
        }
        List<PhotoDTO> page = photos.subList(start, end).stream().map(this::toDTO).toList();
        return new PageImpl<>(page, pageRequest, photos.size());
    }

    private String vectorToString(List<Float> vector) {
        return "[" + vector.stream()
                .map(String::valueOf)
                .collect(Collectors.joining(",")) + "]";
    }

    private PhotoDTO toDTO(Photo photo) {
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
            String thumbExt = photo.getOriginalFilename() != null
                    && photo.getOriginalFilename().toLowerCase().endsWith(".webp") ? "webp" : "jpg";
            dto.setThumbnailUrl(storageService.getThumbnailUrl(photo.getFileHashMd5() + "/thumb." + thumbExt));
            dto.setOriginalUrl(storageService.getPhotoUrl(photo.getFilePath()));
        } catch (Exception e) {
            log.warn("Failed to generate thumbnail URL for photo {}", photo.getId());
        }
        return dto;
    }
}
