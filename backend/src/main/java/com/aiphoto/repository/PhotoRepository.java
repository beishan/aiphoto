package com.aiphoto.repository;

import com.aiphoto.entity.Photo;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface PhotoRepository extends JpaRepository<Photo, Long>, org.springframework.data.jpa.repository.JpaSpecificationExecutor<Photo> {

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.id < :beforeId ORDER BY p.id DESC")
    List<Photo> findBeforeId(@Param("beforeId") long beforeId, Pageable pageable);

    @Query("SELECT DISTINCT p FROM Album a JOIN a.photos p WHERE a.id = :albumId AND p.deletedAt IS NULL ORDER BY p.id DESC")
    Page<Photo> albumPhotos(@Param("albumId") Long albumId, Pageable pageable);

    @Query("SELECT p FROM Album a JOIN a.photos p WHERE a.id = :albumId AND p.deletedAt IS NULL "
            + "ORDER BY CASE WHEN p.exifDate IS NULL THEN 1 ELSE 0 END, p.exifDate ASC, p.id ASC")
    Page<Photo> babyPhotos(@Param("albumId") Long albumId, Pageable pageable);

    @Query("SELECT DISTINCT p FROM FaceCluster f JOIN f.photo p WHERE f.person.id = :personId AND p.deletedAt IS NULL ORDER BY p.id DESC")
    Page<Photo> personPhotos(@Param("personId") Long personId, Pageable pageable);

    @Query("SELECT COALESCE(MAX(p.id), 0) FROM Photo p")
    long maxPhotoId();

    @Query(value = "SELECT EXISTS (SELECT 1 FROM photos WHERE deleted_at IS NULL AND embedding IS NOT NULL)", nativeQuery = true)
    boolean hasSemanticBaseIndex();

    @Query(value = "SELECT EXISTS (SELECT 1 FROM photos WHERE deleted_at IS NULL AND large_embedding IS NOT NULL)", nativeQuery = true)
    boolean hasSemanticLargeIndex();

    String PENDING_INDEX_PHOTOS = """
            FROM photos p WHERE p.deleted_at IS NULL AND p.id > :afterId AND p.id <= :maxId
                AND ((:clip = true AND p.embedding IS NULL)
                    OR (:clipLarge = true AND p.large_embedding IS NULL)
                    OR (:faces = true AND p.faces_indexed = false)
                    OR (:tags = true AND p.tags_indexed = false)
                    OR (:caption = true AND p.caption_indexed = false)
                    OR (:ocr = true AND p.ocr_indexed = false)
                    OR (:baseCaption = true AND p.base_caption IS NULL)
                    OR (:detailed = true AND p.detailed_caption IS NULL)
                    OR (:community = true AND p.detailed_caption_abliterated IS NULL)
                    OR (:gemma = true AND p.detailed_caption_gemma IS NULL)
                    OR (:translation = true AND ((p.ai_caption IS NOT NULL AND p.ai_caption_zh IS NULL)
                        OR (p.base_caption IS NOT NULL AND p.base_caption_zh IS NULL))))
            """;

    @Query(value = "SELECT COUNT(*) " + PENDING_INDEX_PHOTOS, nativeQuery = true)
    long countPendingIndex(@Param("afterId") long afterId, @Param("maxId") long maxId,
            @Param("clipLarge") boolean clipLarge, @Param("clip") boolean clip, @Param("faces") boolean faces,
            @Param("tags") boolean tags, @Param("caption") boolean caption, @Param("ocr") boolean ocr,
            @Param("translation") boolean translation, @Param("baseCaption") boolean baseCaption,
            @Param("detailed") boolean detailed, @Param("community") boolean community, @Param("gemma") boolean gemma);

    @Transactional
    @Modifying
    @Query(value = "INSERT INTO ai_task_photo_results (task_id, photo_id, status) "
            + "SELECT :taskId, p.id, 'PENDING' " + PENDING_INDEX_PHOTOS
            + "ON CONFLICT (task_id, photo_id) DO NOTHING", nativeQuery = true)
    int snapshotPendingIndex(@Param("taskId") long taskId, @Param("afterId") long afterId, @Param("maxId") long maxId,
            @Param("clipLarge") boolean clipLarge, @Param("clip") boolean clip, @Param("faces") boolean faces,
            @Param("tags") boolean tags, @Param("caption") boolean caption, @Param("ocr") boolean ocr,
            @Param("translation") boolean translation, @Param("baseCaption") boolean baseCaption,
            @Param("detailed") boolean detailed, @Param("community") boolean community, @Param("gemma") boolean gemma);

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.inTimeline = true AND p.exifDate >= :start AND p.exifDate < :end ORDER BY p.exifDate DESC, p.id DESC")
    Page<Photo> timelineMonth(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end, Pageable pageable);

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.inTimeline = true AND p.exifDate IS NULL ORDER BY p.id DESC")
    Page<Photo> undatedTimeline(Pageable pageable);

    long countByInTimelineTrueAndExifDateIsNullAndDeletedAtIsNull();

    @Query(value = "SELECT file_hash_md5 FROM photos WHERE deleted_at IS NULL AND file_hash_md5 IS NOT NULL GROUP BY file_hash_md5 HAVING COUNT(*) > 1 ORDER BY file_hash_md5", nativeQuery = true)
    List<String> duplicateHashes(Pageable pageable);

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.fileHashMd5 = :hash ORDER BY p.id")
    Page<Photo> duplicateMembers(@Param("hash") String hash, Pageable pageable);

    @Query("SELECT COUNT(p) FROM Photo p WHERE p.deletedAt IS NULL AND p.fileHashPhash IS NOT NULL")
    long countWithPhash();

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.fileHashPhash IS NOT NULL ORDER BY p.id")
    List<Photo> findPhashCandidates(Pageable pageable);

    @Query(value = "SELECT * FROM photos WHERE deleted_at IS NULL AND id > :afterId AND file_hash_phash ~ '^[0-9a-fA-F]{16}$' ORDER BY id LIMIT :limit", nativeQuery = true)
    List<Photo> similaritySeeds(@Param("afterId") long afterId, @Param("limit") int limit);

    @Query(value = "SELECT * FROM photos WHERE deleted_at IS NULL AND id > :seedId AND file_hash_phash ~ '^[0-9a-fA-F]{16}$' AND (substring(lower(file_hash_phash), 1, 2) = substring(lower(:hash), 1, 2) OR substring(lower(file_hash_phash), 3, 2) = substring(lower(:hash), 3, 2) OR substring(lower(file_hash_phash), 5, 2) = substring(lower(:hash), 5, 2) OR substring(lower(file_hash_phash), 7, 2) = substring(lower(:hash), 7, 2) OR substring(lower(file_hash_phash), 9, 2) = substring(lower(:hash), 9, 2) OR substring(lower(file_hash_phash), 11, 2) = substring(lower(:hash), 11, 2) OR substring(lower(file_hash_phash), 13, 2) = substring(lower(:hash), 13, 2) OR substring(lower(file_hash_phash), 15, 1) = substring(lower(:hash), 15, 1) OR substring(lower(file_hash_phash), 16, 1) = substring(lower(:hash), 16, 1)) ORDER BY id LIMIT 501", nativeQuery = true)
    List<Photo> similarityCandidates(@Param("seedId") long seedId, @Param("hash") String hash);

    @Override
    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL")
    Page<Photo> findAll(Pageable pageable);

    @Override
    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL")
    List<Photo> findAll();

    @Override
    @Query("SELECT p FROM Photo p WHERE p.id = :id AND p.deletedAt IS NULL")
    Optional<Photo> findById(@Param("id") Long id);

    @Modifying
    @Query(value = "UPDATE photos SET like_count = like_count + 1 WHERE id = :id AND deleted_at IS NULL", nativeQuery = true)
    int incrementLikes(@Param("id") Long id);

    @Query("SELECT p.likeCount FROM Photo p WHERE p.id = :id")
    long getLikeCount(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Photo p WHERE p.id = :id AND p.deletedAt IS NULL")
    Optional<Photo> findForIndexing(@Param("id") Long id);

    @Query("""
        SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND (
            (:clip = true AND p.embedding IS NULL) OR
            (:faces = true AND p.facesIndexed = false) OR
            (:tags = true AND p.tagsIndexed = false) OR
            (:caption = true AND p.captionIndexed = false)) ORDER BY p.id
        """)
    List<Photo> findNeedingIndexing(@Param("clip") boolean clip,
            @Param("faces") boolean faces, @Param("tags") boolean tags,
            @Param("caption") boolean caption);

    @Override
    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.id IN :ids")
    List<Photo> findAllById(@Param("ids") Iterable<Long> ids);

    @Override
    @Query("SELECT COUNT(p) FROM Photo p WHERE p.deletedAt IS NULL")
    long count();

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.mediaType = :mediaType")
    Page<Photo> findByMediaType(@Param("mediaType") Photo.MediaType mediaType, Pageable pageable);

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.exifDate BETWEEN :start AND :end ORDER BY p.exifDate DESC")
    List<Photo> findByExifDateRange(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.rating >= :minRating ORDER BY p.rating DESC, p.createdAt DESC")
    Page<Photo> findByMinRating(@Param("minRating") int minRating, Pageable pageable);

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.favorite = true ORDER BY p.id DESC")
    Page<Photo> findFavorites(Pageable pageable);

    @Query("SELECT p FROM Photo p WHERE p.likeCount > 0 AND p.deletedAt IS NULL ORDER BY p.likeCount DESC, p.id DESC")
    Page<Photo> findLiked(Pageable pageable);

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.inTimeline = true AND p.exifDate IS NOT NULL ORDER BY p.exifDate DESC")
    List<Photo> findTimelinePhotos();

    @Query("SELECT p FROM Photo p WHERE p.fileHashMd5 = :hash")
    Optional<Photo> findByFileHashMd5(@Param("hash") String hash);

    @Query("SELECT p FROM Photo p WHERE p.fileHashMd5 IN :hashes")
    List<Photo> findByFileHashMd5InIncludingTrash(@Param("hashes") List<String> hashes);

    @Query(value = "SELECT pg_advisory_xact_lock(hashtext(:hash))", nativeQuery = true)
    void lockFileHash(@Param("hash") String hash);

    @Query(value = "SELECT * FROM photos WHERE deleted_at IS NULL AND embedding <=> CAST(:query_vector AS vector) <= :threshold ORDER BY embedding <=> CAST(:query_vector AS vector) LIMIT :limit", nativeQuery = true)
    List<Photo> findByVectorSimilarity(@Param("query_vector") String queryVector, @Param("threshold") double threshold, @Param("limit") int limit);

    @Query(value = "SELECT * FROM photos WHERE deleted_at IS NULL AND large_embedding <=> CAST(:vector AS vector) <= :threshold ORDER BY large_embedding <=> CAST(:vector AS vector) LIMIT :limit", nativeQuery = true)
    List<Photo> findByLargeVectorSimilarity(@Param("vector") String vector, @Param("threshold") double threshold, @Param("limit") int limit);

    @Query(value = """
        SELECT p.* FROM photos p WHERE p.deleted_at IS NULL AND p.embedding IS NOT NULL
        AND p.embedding <=> CAST(:query_vector AS vector) <= :threshold
        ORDER BY p.embedding <=> CAST(:query_vector AS vector)
        """, nativeQuery = true)
    List<Photo> findAllByVectorSimilarity(@Param("query_vector") String queryVector,
            @Param("threshold") double threshold);

    @Query(value = """
            SELECT p.* FROM photos p WHERE p.deleted_at IS NULL AND (
                to_tsvector('simple', coalesce(p.note, '') || ' ' || coalesce(p.ai_caption, '')) @@ plainto_tsquery('simple', :query)
                OR strpos(lower(p.ocr_text), lower(btrim(:query))) > 0
                OR strpos(p.ai_caption_zh, btrim(:query)) > 0 OR strpos(p.detailed_caption, btrim(:query)) > 0
                OR strpos(p.detailed_caption_gemma, btrim(:query)) > 0 OR strpos(p.base_caption_zh, btrim(:query)) > 0
                OR strpos(lower(p.base_caption), lower(btrim(:query))) > 0
                OR EXISTS (SELECT 1 FROM photo_tags pt JOIN tags t ON t.id = pt.tag_id
                    WHERE pt.photo_id = p.id AND (lower(t.name) IN (lower(btrim(:query)), :localizedTag)
                        OR EXISTS (SELECT 1 FROM tag_aliases a WHERE a.tag_id = t.id AND a.alias = lower(btrim(:query))))))
            """, nativeQuery = true)
    Page<Photo> fullTextSearch(@Param("query") String query, @Param("localizedTag") String localizedTag, Pageable pageable);

    @Query(value = "SELECT EXTRACT(YEAR FROM exif_date) as year, EXTRACT(MONTH FROM exif_date) as month, COUNT(*) as count FROM photos WHERE deleted_at IS NULL AND exif_date IS NOT NULL AND in_timeline = true GROUP BY year, month ORDER BY year DESC, month DESC", nativeQuery = true)
    List<Object[]> getTimelineGrouped();

    @Query(value = "SELECT * FROM photos WHERE deleted_at IS NULL AND file_hash_phash IS NOT NULL", nativeQuery = true)
    List<Photo> findAllWithPhash();

    Optional<Photo> findByFilePath(String filePath);

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.embedding IS NULL")
    List<Photo> findByEmbeddingIsNull();

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.sourceFolderId = :sourceFolderId")
    Page<Photo> findBySourceFolderId(@Param("sourceFolderId") Long sourceFolderId, Pageable pageable);

    @Query("SELECT COUNT(p) FROM Photo p WHERE p.deletedAt IS NULL AND p.sourceFolderId = :sourceFolderId")
    long countBySourceFolderId(@Param("sourceFolderId") Long sourceFolderId);

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NULL AND p.sourceFolderId IN :folderIds ORDER BY p.id DESC")
    Page<Photo> findBySourceFolderIds(@Param("folderIds") List<Long> folderIds, Pageable pageable);

    @Query("SELECT p FROM Photo p WHERE p.deletedAt IS NOT NULL ORDER BY p.deletedAt DESC")
    Page<Photo> findTrash(Pageable pageable);

    @Query("SELECT p.id FROM Photo p WHERE p.deletedAt IS NOT NULL ORDER BY p.deletedAt DESC")
    List<Long> findTrashIds();

    @Query("SELECT p FROM Photo p WHERE p.id = :id AND p.deletedAt IS NOT NULL")
    Optional<Photo> findTrashById(@Param("id") Long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Photo p SET p.deletedAt = NULL WHERE p.deletedAt IS NOT NULL")
    int restoreAllFromTrash();

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Photo p SET p.deletedAt = NULL WHERE p.deletedAt IS NOT NULL AND p.id IN :ids")
    int restoreTrashByIds(@Param("ids") List<Long> ids);

    long countByDeletedAtIsNotNull();
}
