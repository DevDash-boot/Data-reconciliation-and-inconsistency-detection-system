package com.example.recon.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Job 커밋 뒤(JobSucceededEvent) 이어받기를 한다. 실패해도 Job 결과는 그대로이며
 * POST /api/jobs/{id}/carry-over 로 다시 돌릴 수 있다. (#84)
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CarryOverListener {

    private final CarryOverService carryOverService;

    @Order(0)
    @EventListener
    public void onJobSucceeded(JobSucceededEvent event) {
        try {
            CarryOverResult r = carryOverService.carryOver(event.jobId());
            if (r.previousJobId() != null) {
                log.info("Job #{} 이어받기: 직전 #{}, 해소 {}, 이어받음 {}",
                        r.jobId(), r.previousJobId(), r.resolved(), r.inherited());
            }
        } catch (RuntimeException e) {
            log.warn("Job #{} 이어받기 실패 (Job 결과에는 영향 없음): {}", event.jobId(), e.getMessage(), e);
        }
    }
}
