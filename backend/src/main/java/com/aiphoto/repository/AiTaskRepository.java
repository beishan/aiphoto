package com.aiphoto.repository;

import com.aiphoto.entity.AiTask;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface AiTaskRepository extends JpaRepository<AiTask, Long> {
    List<AiTask> findByStatus(AiTask.TaskStatus status);
    List<AiTask> findByType(AiTask.TaskType type);
    List<AiTask> findByTypeAndStatusInOrderByIdAsc(AiTask.TaskType type, List<AiTask.TaskStatus> statuses);
    Page<AiTask> findAllByOrderByCreatedAtDesc(Pageable pageable);
    Page<AiTask> findByStatusInOrderByCreatedAtDescIdDesc(List<AiTask.TaskStatus> statuses, Pageable pageable);
    Page<AiTask> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);

    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO ai_task_photo_results (task_id, photo_id, status, stages_json, errors_json)
            VALUES (:taskId, :photoId, :status, :stages, :errors)
            ON CONFLICT (task_id, photo_id) DO UPDATE
            SET status = EXCLUDED.status, stages_json = EXCLUDED.stages_json, errors_json = EXCLUDED.errors_json
            """, nativeQuery = true)
    void savePhotoResult(@Param("taskId") Long taskId, @Param("photoId") Long photoId,
            @Param("status") String status, @Param("stages") String stages, @Param("errors") String errors);

    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO ai_task_photo_results (task_id, photo_id, status)
            SELECT task.id, CAST(photo_id AS bigint), 'PENDING'
            FROM ai_tasks task CROSS JOIN LATERAL jsonb_array_elements_text(CAST(task.photo_ids_json AS jsonb)) photo_id
            WHERE task.id = :taskId
            ON CONFLICT (task_id, photo_id) DO NOTHING
            """, nativeQuery = true)
    void snapshotSelectedPhotos(@Param("taskId") Long taskId);

    @Query(value = """
            SELECT photo_id FROM ai_task_photo_results
            WHERE task_id = :taskId AND status = 'PENDING' AND photo_id > :afterId
            ORDER BY photo_id
            """, nativeQuery = true)
    List<Long> pendingPhotoIds(@Param("taskId") Long taskId, @Param("afterId") long afterId, Pageable pageable);

    @Query(value = """
            SELECT stages_json AS "stagesJson", errors_json AS "errorsJson"
            FROM ai_task_photo_results WHERE task_id = :taskId AND photo_id = :photoId
            """, nativeQuery = true)
    PhotoResult pendingPhotoResult(@Param("taskId") Long taskId, @Param("photoId") Long photoId);

    @Transactional
    @Modifying
    @Query(value = """
            UPDATE ai_task_photo_results SET status = 'PENDING'
            WHERE task_id = :taskId AND status = 'RUNNING'
            """, nativeQuery = true)
    void requeueInterruptedPhoto(@Param("taskId") Long taskId);

    interface IndexCounts {
        long getPlanned();
        long getSucceeded();
        long getFailed();
    }

    @Query(value = """
            SELECT COUNT(*) AS planned, COUNT(*) FILTER (WHERE status = 'COMPLETED') AS succeeded,
                   COUNT(*) FILTER (WHERE status = 'FAILED') AS failed
            FROM ai_task_photo_results WHERE task_id = :taskId
            """, nativeQuery = true)
    IndexCounts indexCounts(@Param("taskId") Long taskId);

    interface PhotoResult {
        Long getPhotoId();
        String getFilename();
        String getStatus();
        String getStagesJson();
        String getErrorsJson();
    }

    String PHOTO_RESULTS = """
            WITH task AS (
                SELECT id, status, CAST(COALESCE(NULLIF(photo_ids_json, ''), '[]') AS jsonb) AS photo_ids,
                       CAST(COALESCE(NULLIF(result_json, ''), '{}') AS jsonb) AS result
                FROM ai_tasks WHERE id = :taskId
            ), legacy_failures AS (
                SELECT CAST(failure ->> 'photoId' AS bigint) AS photo_id, failure -> 'stages' AS errors
                FROM task CROSS JOIN LATERAL jsonb_array_elements(COALESCE(result -> 'failures', '[]')) failure
            ), candidates AS (
                SELECT CAST(photo_id AS bigint) AS photo_id FROM task
                    CROSS JOIN LATERAL jsonb_array_elements_text(photo_ids) photo_id
                UNION SELECT photo_id FROM ai_task_photo_results WHERE task_id = :taskId
                UNION SELECT photo_id FROM legacy_failures WHERE photo_id IS NOT NULL
                UNION SELECT CAST(result ->> 'photoId' AS bigint) FROM task WHERE result ->> 'photoId' IS NOT NULL
            ), results AS (
                SELECT candidates.photo_id, photos.original_filename AS filename,
                    CASE
                        WHEN saved.status = 'RUNNING' AND task.status = 'STOPPED' THEN 'STOPPED'
                        WHEN saved.status = 'RUNNING' AND task.status = 'FAILED' THEN 'UNKNOWN'
                        WHEN saved.status IS NOT NULL THEN saved.status
                        WHEN legacy_failures.photo_id IS NOT NULL THEN 'FAILED'
                        WHEN task.status = 'COMPLETED' THEN 'COMPLETED'
                        WHEN task.status IN ('PENDING', 'RUNNING', 'PAUSED') THEN
                            CASE WHEN candidates.photo_id = CAST(task.result ->> 'photoId' AS bigint)
                                 THEN 'RUNNING' ELSE 'PENDING' END
                        ELSE 'UNKNOWN'
                    END AS status,
                    COALESCE(saved.stages_json, CASE
                        WHEN candidates.photo_id = CAST(task.result ->> 'photoId' AS bigint)
                            OR jsonb_array_length(task.photo_ids) = 1
                        THEN CAST(task.result -> 'stages' AS text) END) AS stages_json,
                    COALESCE(saved.errors_json, CAST(legacy_failures.errors AS text)) AS errors_json
                FROM candidates CROSS JOIN task
                LEFT JOIN ai_task_photo_results saved ON saved.task_id = task.id AND saved.photo_id = candidates.photo_id
                LEFT JOIN legacy_failures ON legacy_failures.photo_id = candidates.photo_id AND saved.photo_id IS NULL
                LEFT JOIN photos ON photos.id = candidates.photo_id AND photos.deleted_at IS NULL
            )
            """;

    String PHOTO_RESULT_FILTER = """
            WHERE (:status = 'all' OR status = :status
                OR (:status = 'processed' AND status IN ('COMPLETED', 'FAILED')))
            """;

    @Query(value = PHOTO_RESULTS + """
            SELECT photo_id AS "photoId", filename, status, stages_json AS "stagesJson", errors_json AS "errorsJson"
            FROM results
            """ + PHOTO_RESULT_FILTER + "ORDER BY photo_id",
            countQuery = PHOTO_RESULTS + "SELECT COUNT(*) FROM results " + PHOTO_RESULT_FILTER,
            nativeQuery = true)
    Page<PhotoResult> findPhotoResults(@Param("taskId") Long taskId, @Param("status") String status, Pageable pageable);
}
