package com.aiphoto.repository;

import com.aiphoto.entity.PhotoTagExclusion;
import com.aiphoto.entity.PhotoTagId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PhotoTagExclusionRepository extends JpaRepository<PhotoTagExclusion, PhotoTagId> {
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM photo_tag_exclusions e JOIN tags t ON t.id = e.tag_id
                WHERE e.photo_id = :photoId AND t.type = 'AI' AND lower(trim(t.name)) = lower(trim(:name)))
            """, nativeQuery = true)
    boolean hasLegacyAiExclusion(@Param("photoId") Long photoId, @Param("name") String name);
}
