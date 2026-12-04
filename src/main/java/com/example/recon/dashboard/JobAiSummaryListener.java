package com.example.recon.dashboard;

import com.example.recon.job.JobSucceededEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * Job 이 성공하면 AI 요약을 만든다. recon.ai.job-summary.auto=true 이고 AI 가 켜져 있을 때만. (#68)
 * 비동기로 돌아 Job 응답을 늦추지 않고, 실패해도 로그만 남긴다. (Job 은 SUCCESS 그대로)
 */
@Slf4j
@Component
public class JobAiSummaryListener {

    private final JobAiSummaryService summaryService;
    private final boolean auto;

    public JobAiSummaryListener(JobAiSummaryService summaryService,
                                @Value("${recon.ai.job-summary.auto:false}") boolean auto) {
        this.summaryService = summaryService;
        this.auto = auto;
    }

    @Async
    @EventListener
    public void onJobSucceeded(JobSucceededEvent event) {
        if (!auto || !summaryService.isEnabled()) {
            return;
        }
        try {
            summaryService.generate(event.jobId(), false, "system");
            log.info("Job #{} AI 요약 생성", event.jobId());
        } catch (RuntimeException e) {
            log.warn("Job #{} AI 요약 실패 (Job 결과에는 영향 없음): {}", event.jobId(), e.getMessage());
        }
    }
}
