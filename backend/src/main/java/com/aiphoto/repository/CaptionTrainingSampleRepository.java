package com.aiphoto.repository;

import com.aiphoto.entity.CaptionTrainingSample;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CaptionTrainingSampleRepository extends JpaRepository<CaptionTrainingSample, Long> {
    List<CaptionTrainingSample> findByUserIdAndPhotoIdOrderByCreatedAtDescIdDesc(Long userId, Long photoId);
    Optional<CaptionTrainingSample> findByIdAndUserIdAndPhotoId(Long id, Long userId, Long photoId);
}
