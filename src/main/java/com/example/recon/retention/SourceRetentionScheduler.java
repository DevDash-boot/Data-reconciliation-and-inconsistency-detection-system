package com.example.recon.retention;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** recon.retention.source-days 가 1 이상일 때만 매일 돈다 (#87). */
@Component
@ConditionalOnExpression("${recon.retention.source-days:0} > 0")
@RequiredArgsConstructor
public class SourceRetentionScheduler {

    private final SourceRetentionService service;

    @Scheduled(cron = "${recon.retention.cron:0 0 4 * * *}", zone = "Asia/Seoul")
    public void daily() {
        service.runDaily();
    }
}
