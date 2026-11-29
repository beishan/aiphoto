package com.aiphoto.controller;

import com.aiphoto.entity.CaptionTrainingSample;
import com.aiphoto.repository.CaptionTrainingSampleRepository;
import com.aiphoto.repository.PhotoRepository;
import com.aiphoto.repository.UserRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/photos/{photoId}/caption-samples")
@RequiredArgsConstructor
public class CaptionTrainingSampleController {
    private final CaptionTrainingSampleRepository samples;
    private final PhotoRepository photos;
    private final UserRepository users;

    public record Request(String instruction, String originalAnswer, String correctedAnswer,
                          String modelName, String status) {}

    @GetMapping
    public List<CaptionTrainingSample> list(@PathVariable Long photoId, Authentication auth) {
        return samples.findByUserIdAndPhotoIdOrderByCreatedAtDescIdDesc(userId(auth), photoId);
    }

    @PostMapping
    public CaptionTrainingSample create(@PathVariable Long photoId, Authentication auth, @RequestBody Request request) {
        photos.findById(photoId).filter(photo -> photo.getDeletedAt() == null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "照片不存在"));
        var sample = new CaptionTrainingSample();
        sample.setPhotoId(photoId);
        sample.setUserId(userId(auth));
        return save(sample, request);
    }

    @PutMapping("/{id}")
    public CaptionTrainingSample update(@PathVariable Long photoId, @PathVariable Long id,
                                        Authentication auth, @RequestBody Request request) {
        return save(find(id, photoId, userId(auth)), request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long photoId, @PathVariable Long id, Authentication auth) {
        samples.delete(find(id, photoId, userId(auth)));
        return ResponseEntity.noContent().build();
    }

    private CaptionTrainingSample save(CaptionTrainingSample sample, Request request) {
        if (request.instruction() == null || request.instruction().isBlank() || request.instruction().length() > 5000
                || request.correctedAnswer() == null || request.correctedAnswer().isBlank() || request.correctedAnswer().length() > 10000
                || (request.originalAnswer() != null && request.originalAnswer().length() > 10000)
                || (request.modelName() != null && request.modelName().length() > 120)
                || request.status() == null || !List.of("DRAFT", "CONFIRMED", "EXCLUDED").contains(request.status())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请填写有效的指令、修正描述和样本状态");
        }
        sample.setInstruction(request.instruction().trim());
        sample.setOriginalAnswer(request.originalAnswer());
        sample.setCorrectedAnswer(request.correctedAnswer().trim());
        sample.setModelName(request.modelName());
        sample.setStatus(request.status());
        return samples.save(sample);
    }

    private CaptionTrainingSample find(Long id, Long photoId, Long userId) {
        return samples.findByIdAndUserIdAndPhotoId(id, userId, photoId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "训练样本不存在"));
    }

    private Long userId(Authentication auth) {
        return users.findByUsername(auth.getName()).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户不存在")).getId();
    }
}
