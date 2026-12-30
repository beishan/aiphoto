package com.aiphoto.controller;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import com.aiphoto.entity.CrawlJob;
import com.aiphoto.entity.User;
import com.aiphoto.repository.UserRepository;
import com.aiphoto.service.CrawlService;
import com.aiphoto.service.CrawlerExecutorService;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;

@ExtendWith(MockitoExtension.class)
class CrawlPurgeTest {
    @Mock CrawlService service;
    @Mock CrawlerExecutorService executors;
    @Mock UserRepository users;
    @Mock Authentication auth;
    @InjectMocks CrawlController controller;
    private final CrawlJob job = new CrawlJob();

    @BeforeEach
    void setup() {
        User user = new User();
        user.setId(9L);
        when(auth.getName()).thenReturn("owner");
        when(users.findByUsername("owner")).thenReturn(Optional.of(user));
        when(service.getJob(8L, 9L)).thenReturn(job);
    }

    @ParameterizedTest
    @EnumSource(value = CrawlJob.Status.class, names = {"RUNNING", "QUEUED"})
    void cancelBeforeWaitingAndDeleting(CrawlJob.Status status) throws InterruptedException {
        job.setStatus(status);
        controller.purgeJob(8L, auth);
        var order = inOrder(service, executors);
        order.verify(service).cancel(8L, 9L);
        order.verify(executors).awaitJobRelease(8L);
        order.verify(service).purgeJob(8L, 9L);
    }

    @Test
    void timeoutPreventsCleanup() throws InterruptedException {
        job.setStatus(CrawlJob.Status.RUNNING);
        doThrow(IllegalStateException.class).when(executors).awaitJobRelease(8L);
        assertThrows(IllegalStateException.class, () -> controller.purgeJob(8L, auth));
        verify(service, never()).purgeJob(8L, 9L);
    }
}
