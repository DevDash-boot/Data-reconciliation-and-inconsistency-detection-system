package com.example.recon.notification;

import com.example.recon.job.JobFailedEvent;
import com.example.recon.job.JobSucceededEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Job 이벤트를 받아 비동기로 알린다. 실패해도 Job 결과에는 영향이 없다.
 * 지금은 커밋 뒤에 트랜잭션 밖에서 발행되므로 fallbackExecution 이 필요하다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationListener {

    private final NotificationService notificationService;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onJobSucceeded(JobSucceededEvent event) {
        quietly(event.jobId(), () -> notificationService.jobSucceeded(event.jobId()));
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onJobFailed(JobFailedEvent event) {
        quietly(event.jobId(), () -> notificationService.jobFailed(event.jobId()));
    }

    private void quietly(Long jobId, Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            log.warn("Job #{} 알림 처리 실패 (Job 결과에는 영향 없음): {}", jobId, e.getClass().getSimpleName());
        }
    }
}
