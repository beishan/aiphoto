package com.aiphoto.repository;

import com.aiphoto.entity.Tag;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface TagRepository extends JpaRepository<Tag, Long> {
    @Modifying
    @Query(value = "INSERT INTO tags (name, type) VALUES (:name, 'AI') ON CONFLICT (name) DO NOTHING", nativeQuery = true)
    void createAiIfMissing(@Param("name") String name);
    Optional<Tag> findByName(String name);
    List<Tag> findByType(Tag.TagType type);
    List<Tag> findByNameContainingIgnoreCase(String name);
    List<Tag> findByNameIn(Set<String> names);
    List<Tag> findAllByOrderBySortOrderAscCreatedAtDesc();

    @Modifying
    @Query(value = """
            INSERT INTO photo_tag_exclusions (photo_id, tag_id)
            SELECT photo_id, :targetId FROM photo_tag_exclusions WHERE tag_id = :sourceId
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    void copyExclusions(@Param("sourceId") Long sourceId, @Param("targetId") Long targetId);

    @Modifying
    @Query(value = """
            INSERT INTO photo_tags (photo_id, tag_id, confidence, source)
            SELECT source.photo_id, :targetId, source.confidence,
                   CASE WHEN upper(source.source) = 'MANUAL' THEN 'MANUAL' ELSE 'AI' END
            FROM photo_tags source WHERE source.tag_id = :sourceId
                AND (upper(source.source) = 'MANUAL' OR NOT EXISTS (
                    SELECT 1 FROM photo_tag_exclusions e WHERE e.photo_id = source.photo_id AND e.tag_id = :targetId))
            ON CONFLICT (photo_id, tag_id) DO UPDATE
            SET source = EXCLUDED.source,
                confidence = CASE WHEN EXCLUDED.source = 'MANUAL' THEN EXCLUDED.confidence
                                  ELSE GREATEST(photo_tags.confidence, EXCLUDED.confidence) END
            WHERE upper(photo_tags.source) IS DISTINCT FROM 'MANUAL'
            """, nativeQuery = true)
    void mergeLocalizedLinks(@Param("sourceId") Long sourceId, @Param("targetId") Long targetId);

    @Modifying
    @Query(value = """
            DELETE FROM photo_tags pt WHERE pt.tag_id = :targetId AND upper(pt.source) IS DISTINCT FROM 'MANUAL'
                AND EXISTS (SELECT 1 FROM photo_tag_exclusions e WHERE e.photo_id = pt.photo_id AND e.tag_id = pt.tag_id)
            """, nativeQuery = true)
    void removeExcludedAiLinks(@Param("targetId") Long targetId);

    @Query(value = """
            SELECT p.id FROM photos p WHERE p.id IN (
                SELECT photo_id FROM photo_tags WHERE tag_id IN (:sourceId, :targetId)
                UNION SELECT photo_id FROM photo_tag_exclusions WHERE tag_id IN (:sourceId, :targetId))
            ORDER BY p.id FOR UPDATE
            """, nativeQuery = true)
    List<Long> lockLocalizationPhotos(@Param("sourceId") Long sourceId, @Param("targetId") Long targetId);

    @Query(value = "SELECT COUNT(*) FROM photo_tags pt JOIN photos p ON p.id = pt.photo_id WHERE pt.tag_id = :tagId AND p.deleted_at IS NULL", nativeQuery = true)
    long countPhotosByTagId(@Param("tagId") Long tagId);
}
