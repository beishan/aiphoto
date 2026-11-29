package com.aiphoto.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class PhotoDTO {
    private Long id;
    private String ageLabel;
    private String filePath;
    private LocalDateTime exifDate;
    private Double gpsLat;
    private Double gpsLng;
    private Integer rating;
    private String note;
    private String aiCaption;
    private String aiCaptionZh;
    private String baseCaption;
    private String baseCaptionZh;
    private String detailedCaption;
    private String detailedCaptionAbliterated;
    private String detailedCaptionGemma;
    private String ocrText;
    private Integer completedAiIndexes;
    private Integer width;
    private Integer height;
    private Long fileSize;
    private String mediaType;
    private Boolean favorite;
    private long likeCount;
    private Boolean inTimeline;
    private String originalFilename;
    private String thumbnailUrl;
    private String originalUrl;
    private List<String> tags;
    private Long sourceFolderId;
    private LocalDateTime createdAt;
    private LocalDateTime deletedAt;
}
