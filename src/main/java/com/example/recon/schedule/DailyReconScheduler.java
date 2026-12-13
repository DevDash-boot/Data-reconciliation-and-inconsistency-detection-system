package com.example.recon.schedule;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** recon.schedule.enabled=true 이고 mode=DAILY_PERIOD 일 때만 동작한다 (#86). */
@Component
@ConditionalOnExpression("'${recon.schedule.enabled:false}' == 'true' and '${recon.schedule.mode:LATEST_BATCH}' == 'DAILY_PERIOD'")
@RequiredArgsConstructor
@Order(100)   // 중단된 Job 정리(JobRecovery) 뒤에 따라잡는다
public class DailyReconScheduler implements ApplicationRunner {

    private final DailyReconService service;

    @Override
    public void run(ApplicationArguments args) {
        service.catchUp();
    }

    @Scheduled(cron = "${recon.schedule.daily-cron:0 0 3 * * *}", zone = "Asia/Seoul")
    public void daily() {
        service.runDaily();
    }
}
