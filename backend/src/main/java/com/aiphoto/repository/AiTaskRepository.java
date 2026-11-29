package com.aiphoto.repository;

import com.aiphoto.entity.AiTask;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AiTaskRepository extends JpaRepository<AiTask, Long> {
    List<AiTask> findByStatus(AiTask.TaskStatus status);
    List<AiTask> findByType(AiTask.TaskType type);
    List<AiTask> findByStatusIn(List<AiTask.TaskStatus> statuses);
    Page<AiTask> findAllByOrderByCreatedAtDesc(Pageable pageable);
    Page<AiTask> findByStatusInOrderByCreatedAtDescIdDesc(List<AiTask.TaskStatus> statuses, Pageable pageable);
    Page<AiTask> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);
}
