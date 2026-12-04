package com.aiphoto.repository;

import com.aiphoto.entity.Tag;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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

    String TAG_MATCH = """
            FROM tags t WHERE :search = '' OR strpos(lower(t.name), lower(:search)) > 0
                OR t.name IN (:aliases) OR EXISTS (SELECT 1 FROM tag_aliases a
                    WHERE a.tag_id = t.id AND strpos(a.alias, lower(:search)) > 0)
            """;

    @Query(value = "SELECT t.* " + TAG_MATCH + "ORDER BY t.sort_order ASC NULLS LAST, t.created_at DESC, t.id DESC",
            countQuery = "SELECT count(*) " + TAG_MATCH, nativeQuery = true)
    Page<Tag> findMatchingPage(@Param("search") String search, @Param("aliases") Set<String> aliases, Pageable pageable);

    String ENGLISH_NAMES = """
            FROM tags WHERE name ~ '[A-Za-z]' AND name !~ '[^A-Za-z0-9 ._''&+()/:-]'
            """;

    @Query(value = "SELECT * " + ENGLISH_NAMES + "ORDER BY lower(name), id",
            countQuery = "SELECT count(*) " + ENGLISH_NAMES, nativeQuery = true)
    Page<Tag> findEnglishPage(Pageable pageable);

    @Query(value = "SELECT t.* FROM tags t JOIN tag_aliases a ON a.tag_id = t.id WHERE a.alias = lower(btrim(:name))",
            nativeQuery = true)
    Optional<Tag> findByAlias(@Param("name") String name);

    @Modifying
    @Query(value = "INSERT INTO tag_aliases (alias, tag_id) VALUES (lower(btrim(:name)), :tagId) "
            + "ON CONFLICT (alias) DO UPDATE SET tag_id = EXCLUDED.tag_id", nativeQuery = true)
    void saveAlias(@Param("name") String name, @Param("tagId") Long tagId);

    @Modifying
    @Query(value = "UPDATE tag_aliases SET tag_id = :targetId WHERE tag_id = :sourceId", nativeQuery = true)
    void moveAliases(@Param("sourceId") Long sourceId, @Param("targetId") Long targetId);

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
