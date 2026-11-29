package com.aiphoto.controller;

import com.aiphoto.entity.AiTask;
import com.aiphoto.async.PhotoIndexingService;
import com.aiphoto.repository.AiTaskRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.List;

@RestController
@RequestMapping("/api/tasks")
@RequiredArgsConstructor
public class TaskController {

    private final AiTaskRepository aiTaskRepository;
    private final PhotoIndexingService photoIndexingService;

    @PostMapping("/{id}/control")
    public AiTask control(@PathVariable Long id, @RequestBody TaskControl request) {
        return photoIndexingService.control(id, request.action());
    }

    public record TaskControl(String action) {}

    @GetMapping
    public ResponseEntity<Page<AiTask>> listTasks(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "all") String status) {
        var pageable = PageRequest.of(page, size);
        return ResponseEntity.ok(switch (status) {
            case "all" -> aiTaskRepository.findAllByOrderByCreatedAtDescIdDesc(pageable);
            case "running" -> aiTaskRepository.findByStatusInOrderByCreatedAtDescIdDesc(
                    List.of(AiTask.TaskStatus.PENDING, AiTask.TaskStatus.RUNNING, AiTask.TaskStatus.PAUSED), pageable);
            case "completed" -> aiTaskRepository.findByStatusInOrderByCreatedAtDescIdDesc(
                    List.of(AiTask.TaskStatus.COMPLETED), pageable);
            case "failed" -> aiTaskRepository.findByStatusInOrderByCreatedAtDescIdDesc(
                    List.of(AiTask.TaskStatus.FAILED), pageable);
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "无效的任务状态");
        });
    }

    @GetMapping("/{id}")
    public ResponseEntity<AiTask> getTask(@PathVariable Long id) {
        return aiTaskRepository.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
