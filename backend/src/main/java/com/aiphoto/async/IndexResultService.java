package com.aiphoto.async;

import com.aiphoto.ai.AiServiceClient;
import com.aiphoto.ai.YoloCategories;
import com.aiphoto.entity.*;
import com.aiphoto.repository.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Commits each successful inference stage in a short, idempotent transaction. */
@Service
@RequiredArgsConstructor
public class IndexResultService {
    private final PhotoRepository photoRepository;
    private final FaceClusterRepository faceRepository;
    private final PersonRepository personRepository;
    private final TagRepository tagRepository;
    private final PhotoTagRepository photoTagRepository;
    private final CategoryRepository categoryRepository;
    private final ObjectMapper objectMapper;
    private final PhotoTagExclusionRepository exclusions;

    @Transactional
    public void saveEmbedding(Long photoId, List<Float> embedding) {
        Photo photo = locked(photoId);
        if (photo.getEmbedding() != null) return;
        photo.setEmbedding(vector(embedding));
        photoRepository.save(photo);
    }

    @Transactional
    public void saveFaces(Long photoId, AiServiceClient.FaceDetectionResponse response, double distance) {
        // Serialize clustering across photos to avoid creating the same person concurrently.
        faceRepository.lockClustering();
        Photo photo = locked(photoId);
        if (photo.isFacesIndexed()) return;
        if (response == null || response.getFaces() == null) {
            throw new IllegalArgumentException("AI 服务未返回人脸结果");
        }
        Set<Long> people = new HashSet<>();
        List<FaceCluster> legacy = faceRepository.findByPhoto(photo);
        if (legacy.isEmpty()) {
            for (var face : response.getFaces()) {
                float[] embedding = vector(face.getEmbedding());
                List<Long> candidates = faceRepository.findPersonIdByVectorSimilarity(
                        vectorString(embedding), distance, 1);
                Person person = candidates.isEmpty() || candidates.get(0) == null ? null
                        : personRepository.findById(candidates.get(0)).orElse(null);
                if (person == null) person = new Person();
                if (photo.getExifDate() != null) {
                    if (person.getFirstSeen() == null || photo.getExifDate().isBefore(person.getFirstSeen())) {
                        person.setFirstSeen(photo.getExifDate());
                    }
                    if (person.getLastSeen() == null || photo.getExifDate().isAfter(person.getLastSeen())) {
                        person.setLastSeen(photo.getExifDate());
                    }
                }
                person = personRepository.save(person);
                FaceCluster cluster = new FaceCluster();
                cluster.setPhoto(photo);
                cluster.setPerson(person);
                cluster.setEmbedding(embedding);
                cluster.setConfidence(face.getConfidence());
                cluster.setBboxJson(json(face.getBbox()));
                cluster = faceRepository.saveAndFlush(cluster);
                if (person.getCoverFace() == null) {
                    person.setCoverFace(cluster);
                    personRepository.save(person);
                }
                people.add(person.getId());
            }
        } else {
            // Keep legacy/manual assignments; never insert a second copy on retry.
            for (FaceCluster face : legacy) {
                if (face.getPerson() != null) people.add(face.getPerson().getId());
            }
        }
        personRepository.flush();
        people.forEach(personRepository::refreshPhotoCount);
        photo.setFacesIndexed(true);
        photoRepository.save(photo);
    }

    @Transactional
    public void saveTags(Long photoId, AiServiceClient.ClassifyResponse response) {
        Photo photo = locked(photoId);
        if (photo.isTagsIndexed()) return;
        if (response == null || response.getTags() == null) {
            throw new IllegalArgumentException("AI 服务未返回目标标签");
        }
        Set<String> icons = new HashSet<>();
        record NamedDetection(String name, AiServiceClient.ClassifyResponse.TagResult detection) {}
        var detections = response.getTags().stream()
                .filter(detection -> detection.getName() != null && !detection.getName().isBlank())
                .map(detection -> new NamedDetection(localizedTagName(detection.getName()), detection))
                .sorted(Comparator.comparing(NamedDetection::name))
                .toList();
        for (var entry : detections) {
            var detection = entry.detection();
            String rawName = detection.getName().strip();
            String name = entry.name();
            if (hasLegacyTagExclusion(photoId, name)) continue;
            String category = YoloCategories.category(rawName, detection.getCategory());
            tagRepository.createAiIfMissing(name);
            Tag tag = tagRepository.findByName(name).orElseThrow();
            if (tag.getType() != Tag.TagType.MANUAL) {
                tag.setCategory(category);
                tagRepository.save(tag);
            }
            PhotoTagId id = new PhotoTagId();
            id.setPhotoId(photoId);
            id.setTagId(tag.getId());
            if (exclusions.existsById(id)) continue;
            PhotoTag link = photoTagRepository.findById(id).orElse(null);
            if (link == null || link.getSource() != Tag.TagType.MANUAL) {
                if (link == null) link = new PhotoTag();
                link.setPhotoId(photoId);
                link.setTagId(tag.getId());
                link.setSource(Tag.TagType.AI);
                link.setConfidence(detection.getConfidence());
                photoTagRepository.save(link);
            }
            String icon = YoloCategories.icon(detection.getName(), category);
            if (icon != null) icons.add(icon);
        }
        for (Category category : categoryRepository.findByIsSystemTrue()) {
            if (icons.contains(category.getIcon())) {
                categoryRepository.addPhotoToCategoryNative(category.getId(), photoId);
                categoryRepository.updatePhotoCount(category.getId());
            }
        }
        photo.setTagsIndexed(true);
        photoRepository.save(photo);
    }

    @Transactional
    public void saveCaption(Long photoId, String caption) {
        if (caption == null || caption.isBlank()) throw new IllegalArgumentException("AI 描述为空");
        Photo photo = locked(photoId);
        if (photo.isCaptionIndexed()) return;
        photo.setAiCaption(caption);
        photo.setCaptionIndexed(true);
        photoRepository.save(photo);
    }

    @Transactional
    public void saveOcr(Long photoId, String text) {
        if (text == null) throw new IllegalArgumentException("OCR 服务未返回识别结果");
        Photo photo = locked(photoId);
        if (photo.isOcrIndexed()) return;
        photo.setOcrText(text.replace("\u0000", ""));
        photo.setOcrIndexed(true);
        photoRepository.save(photo);
    }

    @Transactional
    public void saveCaptionTranslation(Long photoId, String caption, String translation) {
        if (translation == null || translation.isBlank()) throw new IllegalArgumentException("图片描述翻译为空");
        Photo photo = locked(photoId);
        if (caption.equals(photo.getAiCaption()) && photo.getAiCaptionZh() == null) {
            photo.setAiCaptionZh(translation);
            photoRepository.save(photo);
        }
    }

    @Transactional
    public void saveBaseCaption(Long id, String caption) {
        if (caption == null || caption.isBlank()) throw new IllegalArgumentException("基础图片描述为空");
        Photo photo = locked(id);
        if (photo.getBaseCaption() == null) {
            photo.setBaseCaption(caption);
            photoRepository.save(photo);
        }
    }

    @Transactional
    public void saveBaseCaptionTranslation(Long id, String caption, String translation) {
        if (translation == null || translation.isBlank()) throw new IllegalArgumentException("基础描述翻译为空");
        Photo photo = locked(id);
        if (caption.equals(photo.getBaseCaption()) && photo.getBaseCaptionZh() == null) {
            photo.setBaseCaptionZh(translation);
            photoRepository.save(photo);
        }
    }

    @Transactional
    public void saveLargeEmbedding(Long id, List<Float> values) {
        Photo photo = locked(id);
        if (photo.getLargeEmbedding() == null) {
            photo.setLargeEmbedding(vector(values, 768));
            photoRepository.save(photo);
        }
    }

    @Transactional
    public void saveDetailedCaption(Long id, String caption) {
        saveDetailedCaption(id, caption, false);
    }

    @Transactional
    public void saveDetailedCaption(Long id, String caption, boolean replace) {
        if (caption == null || caption.isBlank()) throw new IllegalArgumentException("详细图片描述为空");
        Photo photo = locked(id);
        if (replace || photo.getDetailedCaption() == null) {
            photo.setDetailedCaption(caption);
            photoRepository.save(photo);
        }
    }

    @Transactional
    public void saveCommunityCaption(Long id, String caption) {
        if (caption == null || caption.isBlank()) throw new IllegalArgumentException("详细图片描述为空");
        Photo photo = locked(id);
        photo.setDetailedCaptionAbliterated(caption);
        photoRepository.save(photo);
    }

    @Transactional
    public void saveGemmaCaption(Long id, String caption) {
        if (caption == null || caption.isBlank()) throw new IllegalArgumentException("Gemma 详细描述为空");
        Photo photo = locked(id);
        photo.setDetailedCaptionGemma(caption);
        photo.setGemmaSummary(null);
        photo.setGemmaBehavior(null);
        photo.setGemmaDescription(null);
        JsonNode result = parseGemma(caption);
        if (result == null) {
            photo.setGemmaParseStatus("INVALID");
            photoRepository.save(photo);
            return;
        }
        photo.setGemmaSummary(result.get("summary").asText().trim());
        photo.setGemmaBehavior(result.get("behavior").asText().trim());
        photo.setGemmaDescription(result.get("description").asText().trim());
        photo.setGemmaParseStatus("OK");
        Set<String> names = new HashSet<>();
        result.get("tags").forEach(value -> {
            String name = localizedTagName(value.asText());
            if (!name.isEmpty() && name.length() <= 50) names.add(name);
        });
        for (String name : names.stream().sorted().toList()) {
            if (hasLegacyTagExclusion(id, name)) continue;
            tagRepository.createAiIfMissing(name);
            Tag tag = tagRepository.findByName(name).orElseThrow();
            PhotoTagId linkId = new PhotoTagId();
            linkId.setPhotoId(id);
            linkId.setTagId(tag.getId());
            if (exclusions.existsById(linkId) || photoTagRepository.existsById(linkId)) continue;
            PhotoTag link = new PhotoTag();
            link.setPhotoId(id);
            link.setTagId(tag.getId());
            link.setSource(Tag.TagType.AI);
            photoTagRepository.save(link);
        }
        photoRepository.save(photo);
    }

    private boolean hasLegacyTagExclusion(Long photoId, String canonicalName) {
        String alias = YoloCategories.englishAlias(canonicalName);
        return alias != null && exclusions.hasLegacyAiExclusion(photoId, alias);
    }

    private String localizedTagName(String name) {
        if (name.chars().noneMatch(character -> character >= 'A' && character <= 'Z'
                || character >= 'a' && character <= 'z')) return name.strip();
        return tagRepository.findByAlias(name).map(Tag::getName).orElseGet(() -> {
            String localized = YoloCategories.chineseName(name);
            return localized == null ? name.strip() : localized;
        });
    }

    private JsonNode parseGemma(String caption) {
        String text = caption.trim();
        if (text.startsWith("```")) {
            int firstLine = text.indexOf('\n');
            int end = text.lastIndexOf("```");
            if (firstLine < 0 || end <= firstLine) return null;
            text = text.substring(firstLine + 1, end).trim();
        }
        try {
            JsonNode root = objectMapper.readTree(text);
            if (root == null || !root.isObject() || !root.path("tags").isArray()
                    || root.path("tags").size() > 20 || !root.path("summary").isTextual()
                    || root.path("summary").asText().isBlank() || !root.path("behavior").isTextual()
                    || !root.path("description").isTextual() || root.path("description").asText().isBlank()) return null;
            for (JsonNode tag : root.path("tags")) if (!tag.isTextual()) return null;
            return root;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private Photo locked(Long id) {
        return photoRepository.findForIndexing(id)
                .orElseThrow(() -> new IllegalArgumentException("照片不存在或已删除"));
    }

    public static float[] vector(List<Float> values) {
        return vector(values, 512);
    }

    private static float[] vector(List<Float> values, int dimensions) {
        if (values == null || values.size() != dimensions) {
            throw new IllegalArgumentException("AI 向量必须为 " + dimensions + " 维，请检查模型兼容性");
        }
        float[] result = new float[dimensions];
        double norm = 0;
        for (int i = 0; i < result.length; i++) {
            Float value = values.get(i);
            if (value == null || !Float.isFinite(value)) {
                throw new IllegalArgumentException("AI 向量含无效数值");
            }
            result[i] = value;
            norm += value * (double) value;
        }
        if (norm == 0) throw new IllegalArgumentException("AI 向量不能为零向量");
        return result;
    }

    private String vectorString(float[] vector) {
        return java.util.Arrays.toString(vector);
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("无法保存 AI 结果", exception);
        }
    }
}
