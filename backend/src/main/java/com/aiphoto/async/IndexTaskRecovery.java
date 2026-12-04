package com.aiphoto.async;

import com.aiphoto.entity.AiTask;
import com.aiphoto.repository.AiTaskRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.core.task.TaskRejectedException;

@Component
@RequiredArgsConstructor
public class IndexTaskRecovery {
    private final AiTaskRepository tasks;
    private final PhotoIndexingService indexing;

    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        // A full worker queue can run tasks on the caller. Keep application startup independent.
        Thread.ofVirtual().name("index-task-recovery").start(this::recoverQueuedTasks);
    }

    private void recoverQueuedTasks() {
        for (AiTask task : tasks.findByTypeAndStatusInOrderByIdAsc(AiTask.TaskType.INDEX,
                List.of(AiTask.TaskStatus.PENDING, AiTask.TaskStatus.RUNNING))) {
            try {
                indexing.resumeInterruptedTask(task.getId());
            } catch (TaskRejectedException rejected) {
                // The executor stops accepting work during shutdown. It will be picked up on next startup.
                return;
            }
        }
    }
}
