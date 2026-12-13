package com.aiphoto.controller;

import com.aiphoto.dto.PhotoDTO;
import com.aiphoto.dto.PhotoDetailDTO;
import com.aiphoto.entity.AiTask;
import com.aiphoto.exception.DuplicateFileException;
import com.aiphoto.entity.Photo;
import com.aiphoto.entity.User;
import com.aiphoto.repository.AiTaskRepository;
import com.aiphoto.repository.PhotoRepository;
import com.aiphoto.repository.UserRepository;
import com.aiphoto.async.PhotoIndexingService;
import com.aiphoto.service.PhotoService;
import com.aiphoto.service.TrashCleanupService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/photos")
@RequiredArgsConstructor
public class PhotoController {

    private final PhotoService photoService;
    private final UserRepository userRepository;
    private final PhotoRepository photoRepository;
    private final AiTaskRepository aiTaskRepository;
    private final PhotoIndexingService photoIndexingService;
    private final TrashCleanupService trashCleanupService;
    private final com.aiphoto.service.PhotoChatService photoChatService;

    public record ChatRequest(List<com.aiphoto.service.PhotoChatService.Message> messages, String model) {}
    public record CaptionRequest(String text, String model) {}
    public record CaptionTestRequest(String model, String prompt) {}

    @PostMapping("/{id}/caption-test")
    public Map<String, String> testCaption(@PathVariable Long id, @RequestBody CaptionTestRequest request) throws Exception {
        return Map.of("caption", photoChatService.testCaption(id, request.model(), request.prompt()));
    }

    @PostMapping("/{id}/ai-chat")
    public Map<String, String> chat(@PathVariable Long id, @RequestBody ChatRequest request) throws Exception {
        return Map.of("reply", photoChatService.chat(id, request.messages(), request.model()));
    }

    @PutMapping("/{id}/detailed-caption")
    public ResponseEntity<Void> saveDetailedCaption(@PathVariable Long id, @RequestBody CaptionRequest request) {
        photoChatService.saveCaption(id, request.text(), request.model());
        return ResponseEntity.noContent().build();
    }

    @GetMapping
    public ResponseEntity<Page<PhotoDTO>> listPhotos(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(photoService.listPhotos(PageRequest.of(page, size)));
    }

    @GetMapping("/browse")
    public ResponseEntity<com.aiphoto.dto.PhotoCursorPage> browsePhotos(
            @RequestParam(required = false) Long beforeId,
            @RequestParam(defaultValue = "40") int size) {
        return ResponseEntity.ok(photoService.browsePhotos(beforeId, size));
    }

    @PostMapping("/upload")
    public ResponseEntity<PhotoDTO> uploadPhoto(@RequestParam("file") MultipartFile file, Authentication authentication) throws Exception {
        Long userId = getUserId(authentication);
        return ResponseEntity.ok(photoService.uploadPhoto(file, userId));
    }

    @PostMapping("/batch-upload")
    public ResponseEntity<List<Map<String, Object>>> batchUpload(
            @RequestParam("files") MultipartFile[] files,
            Authentication authentication) {
        Long userId = getUserId(authentication);
        List<Map<String, Object>> results = new java.util.ArrayList<>();

        for (MultipartFile file : files) {
            Map<String, Object> result = new java.util.HashMap<>();
            result.put("fileName", file.getOriginalFilename());
            try {
                PhotoDTO dto = photoService.uploadPhoto(file, userId);
                result.put("success", true);
                result.put("photo", dto);
            } catch (DuplicateFileException e) {
                result.put("success", false);
                result.put("error", "duplicate");
                result.put("message", e.getMessage());
            } catch (Exception e) {
                result.put("success", false);
                result.put("error", "failed");
                result.put("message", e.getMessage());
            }
            results.add(result);
        }

        return ResponseEntity.ok(results);
    }

    @GetMapping("/{id}")
    public ResponseEntity<PhotoDTO> getPhoto(@PathVariable Long id) {
        return ResponseEntity.ok(photoService.getPhoto(id));
    }

    @GetMapping("/{id}/detail")
    public ResponseEntity<PhotoDetailDTO> getPhotoDetail(@PathVariable Long id) {
        return ResponseEntity.ok(photoService.getPhotoDetail(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<PhotoDTO> updatePhoto(@PathVariable Long id, @RequestBody PhotoDTO updates) {
        return ResponseEntity.ok(photoService.updatePhoto(id, updates));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deletePhoto(@PathVariable Long id) {
        photoService.deletePhoto(id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/batch")
    public ResponseEntity<Map<String, Object>> batchDeletePhotos(@RequestBody List<Long> ids) {
        int success = 0;
        int fail = 0;
        for (Long id : ids) {
            try {
                photoService.deletePhoto(id);
                success++;
            } catch (Exception e) {
                fail++;
            }
        }
        return ResponseEntity.ok(Map.of("success", success, "fail", fail));
    }

    @GetMapping("/trash")
    public ResponseEntity<Page<PhotoDTO>> listTrash(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(photoService.listTrash(PageRequest.of(page, size)));
    }

    @GetMapping("/trash/count")
    public ResponseEntity<Map<String, Long>> countTrash() {
        return ResponseEntity.ok(Map.of("count", photoService.countTrash()));
    }

    @PostMapping("/trash/{id}/restore")
    public ResponseEntity<PhotoDTO> restorePhoto(@PathVariable Long id) {
        return ResponseEntity.ok(photoService.restorePhoto(id));
    }

    @PostMapping("/trash/restore-all")
    public ResponseEntity<Map<String, Integer>> restoreAllTrash() {
        return ResponseEntity.ok(Map.of("restored", photoService.restoreAllTrash()));
    }

    @PostMapping("/trash/batch-restore")
    public ResponseEntity<Map<String, Integer>> restoreTrashByIds(@RequestBody List<Long> ids) {
        return ResponseEntity.ok(Map.of("restored", photoService.restoreTrashByIds(ids)));
    }

    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/trash/batch")
    public ResponseEntity<Map<String, Integer>> permanentDeleteTrashByIds(@RequestBody List<Long> ids) {
        int success = 0;
        int fail = 0;
        for (Long id : ids) {
            try {
                photoService.permanentDeletePhoto(id);
                success++;
            } catch (Exception exception) {
                fail++;
            }
        }
        return ResponseEntity.ok(Map.of("success", success, "fail", fail));
    }

    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/trash/{id}")
    public ResponseEntity<Void> permanentDeletePhoto(@PathVariable Long id) {
        photoService.permanentDeletePhoto(id);
        return ResponseEntity.noContent().build();
    }

    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/trash")
    public ResponseEntity<Map<String, Integer>> clearTrash() {
        TrashCleanupService.TrashCleanupResult result = trashCleanupService.clearTrash();
        return ResponseEntity.ok(Map.of("success", result.success(), "fail", result.fail()));
    }

    @PostMapping("/{id}/like")
    public Map<String, Long> likePhoto(@PathVariable Long id) {
        return Map.of("likeCount", photoService.likePhoto(id));
    }

    @PostMapping("/batch-favorite")
    public ResponseEntity<Map<String, Object>> batchFavorite(@RequestBody Map<String, Object> request) {
        @SuppressWarnings("unchecked")
        List<Long> ids = ((List<Number>) request.get("ids")).stream().map(Number::longValue).toList();
        Boolean favorite = (Boolean) request.get("favorite");
        int success = 0;
        for (Long id : ids) {
            try {
                PhotoDTO dto = new PhotoDTO();
                dto.setFavorite(favorite);
                photoService.updatePhoto(id, dto);
                success++;
            } catch (Exception e) {
                // skip
            }
        }
        return ResponseEntity.ok(Map.of("success", success, "total", ids.size()));
    }

    @PostMapping("/batch-rating")
    public ResponseEntity<Map<String, Object>> batchRating(@RequestBody Map<String, Object> request) {
        @SuppressWarnings("unchecked")
        List<Long> ids = ((List<Number>) request.get("ids")).stream().map(Number::longValue).toList();
        Integer rating = (Integer) request.get("rating");
        int success = 0;
        for (Long id : ids) {
            try {
                PhotoDTO dto = new PhotoDTO();
                dto.setRating(rating);
                photoService.updatePhoto(id, dto);
                success++;
            } catch (Exception e) {
                // skip
            }
        }
        return ResponseEntity.ok(Map.of("success", success, "total", ids.size()));
    }

    @PostMapping("/batch-timeline")
    public ResponseEntity<Map<String, Object>> batchTimeline(@RequestBody Map<String, Object> request) {
        @SuppressWarnings("unchecked")
        List<Long> ids = ((List<Number>) request.get("ids")).stream().map(Number::longValue).toList();
        Boolean inTimeline = (Boolean) request.get("inTimeline");
        photoService.batchToggleTimeline(ids, inTimeline);
        return ResponseEntity.ok(Map.of("success", ids.size(), "total", ids.size()));
    }

    @PostMapping("/batch-note")
    public ResponseEntity<Map<String, Object>> batchNote(@RequestBody Map<String, Object> request) {
        @SuppressWarnings("unchecked")
        List<Long> ids = ((List<Number>) request.get("ids")).stream().map(Number::longValue).toList();
        String note = (String) request.get("note");
        photoService.batchSetNote(ids, note);
        return ResponseEntity.ok(Map.of("success", ids.size(), "total", ids.size()));
    }

    @PostMapping("/{id}/toggle-timeline")
    public ResponseEntity<PhotoDTO> toggleTimeline(@PathVariable Long id) {
        return ResponseEntity.ok(photoService.toggleTimeline(id));
    }

    @GetMapping("/liked")
    public ResponseEntity<Page<PhotoDTO>> getLiked(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(photoService.getLiked(PageRequest.of(Math.max(0, page), Math.clamp(size, 1, 200))));
    }

    @GetMapping("/favorites")
    public ResponseEntity<Page<PhotoDTO>> getFavorites(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(photoService.getFavorites(PageRequest.of(page, size)));
    }

    @GetMapping("/rated")
    public ResponseEntity<Page<PhotoDTO>> getByRating(
            @RequestParam(defaultValue = "3") int minRating,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(photoService.getByRating(minRating, PageRequest.of(page, size)));
    }

    private Long getUserId(Authentication authentication) {
        String username = authentication.getName();
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new RuntimeException("User not found"));
        return user.getId();
    }

    @PostMapping("/index-all")
    public ResponseEntity<Map<String, Object>> indexAllPhotos(Authentication authentication,
            @RequestParam(defaultValue = "false") boolean advancedCaption,
            @RequestParam(defaultValue = "false") boolean detailedCaption,
            @RequestParam(required = false) List<String> detailedModels,
            @RequestParam(required = false) List<String> stages) {
        List<String> models = detailedModels == null ? (detailedCaption ? List.of("qwen_caption") : List.of()) : detailedModels;
        var plan = stages == null ? photoIndexingService.planPendingPhotos(advancedCaption, models)
                : photoIndexingService.planPendingPhotos(stages);
        if (plan.total() == 0) {
            return ResponseEntity.ok(Map.of("taskId", 0, "count", 0, "message", "No photos to index"));
        }


        AiTask aiTask = new AiTask();
        aiTask.setType(AiTask.TaskType.INDEX);
        aiTask.setPhotoIdsJson("[]");
        aiTask.setRequestJson(writeIndexRequest(new IndexSelectedRequest(null, advancedCaption, detailedCaption, stages, stages == null ? models : null)));
        Long userId = getUserId(authentication);
        aiTask.setIndexUserId(userId);
        var pendingTask = photoIndexingService.preparePendingTask(aiTask, plan);
        photoIndexingService.indexPendingPhotos(pendingTask.id(), plan, pendingTask.count(), userId);

        return ResponseEntity.ok(Map.of("taskId", pendingTask.id(), "count", pendingTask.count()));
    }

    @PostMapping("/index-selected")
    public ResponseEntity<Map<String, Object>> indexSelected(
            @RequestBody IndexSelectedRequest request, Authentication authentication) {
        if (request.ids() == null || request.ids().isEmpty() || request.ids().size() > 1000
                || request.ids().stream().anyMatch(id -> id == null || id <= 0)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "请选择 1 至 1000 张照片");
        }
        List<Long> ids = request.ids().stream().distinct().toList();
        if (request.stages() != null) photoIndexingService.validateSelectedStages(request.stages());
        if (request.detailedModels() != null) {
            photoIndexingService.validateDetailedModels(request.detailedModels());
            if (!request.detailedModels().isEmpty()) photoIndexingService.validateSelectedStages(request.detailedModels());
        }
        if (photoRepository.findAllById(ids).size() != ids.size()) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "部分照片不存在或已删除");
        }
        Long userId = getUserId(authentication);
        AiTask task = new AiTask();
        task.setType(AiTask.TaskType.INDEX);
        task.setPhotoIdsJson(ids.toString());
        task.setIndexUserId(userId);
        task.setRequestJson(writeIndexRequest(request));
        task = aiTaskRepository.save(task);
        if (request.stages() != null) {
            photoIndexingService.indexSelectedStages(task.getId(), ids, userId, request.stages().stream().distinct().toList());
        } else if (request.detailedModels() != null) {
            photoIndexingService.indexPhotosWithModels(task.getId(), ids, userId, request.advancedCaption(), request.detailedModels());
        } else {
            photoIndexingService.indexPhotos(task.getId(), ids, userId, request.advancedCaption(), request.detailedCaption());
        }
        return ResponseEntity.ok(Map.of("taskId", task.getId(), "count", ids.size()));
    }

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties("automatic")
    public record IndexSelectedRequest(List<Long> ids, boolean advancedCaption, boolean detailedCaption, List<String> stages, List<String> detailedModels) {
        public IndexSelectedRequest(List<Long> ids, boolean advancedCaption, boolean detailedCaption, List<String> stages) {
            this(ids, advancedCaption, detailedCaption, stages, null);
        }
    }

    private String writeIndexRequest(IndexSelectedRequest request) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(request);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("无法保存任务参数", exception);
        }
    }
}
