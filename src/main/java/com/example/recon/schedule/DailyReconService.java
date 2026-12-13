package com.example.recon.schedule;

import com.example.recon.ingest.IngestService;
import com.example.recon.job.JobRequest;
import com.example.recon.job.JobResponse;
import com.example.recon.job.ReconciliationJobService;
import com.example.recon.upload.UploadType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 날짜 단위 정기 대조 (#86): 수집(#85) → 기간 Job(#77, 유예 #83) → 이어받기·자동 해소(#84, 이벤트).
 * 대상 날짜 계산에만 현재 시각을 쓰고, 대조 판정에는 쓰지 않는다.
 */
@Service
@Slf4j
public class DailyReconService {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final int STALE_HOURS = 2;

    private final ScheduledRunStore store;
    private final IngestService ingestService;
    private final ReconciliationJobService jobService;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final String strategy;
    private final int graceMinutes;
    private final int catchUpDays;

    public DailyReconService(ScheduledRunStore store, IngestService ingestService, ReconciliationJobService jobService,
                             JdbcTemplate jdbc, Clock clock,
                             @Value("${recon.schedule.strategy:EXACT}") String strategy,
                             @Value("${recon.schedule.grace-minutes:30}") int graceMinutes,
                             @Value("${recon.schedule.catch-up-days:7}") int catchUpDays) {
        this.store = store;
        this.ingestService = ingestService;
        this.jobService = jobService;
        this.jdbc = jdbc;
        this.clock = clock;
        this.strategy = strategy;
        this.graceMinutes = graceMinutes;
        this.catchUpDays = catchUpDays;
    }

    LocalDate yesterday() {
        return LocalDate.now(clock.withZone(SEOUL)).minusDays(1);
    }

    /** 매일 실행: 어제를 대조하고, 그 전날 Job 에 보류 건이 있으면 데이터가 다 찬 지금 한 번 더 대조한다. */
    public void runDaily() {
        LocalDate target = yesterday();
        run(target, false);
        recheck(target.minusDays(1));
    }

    /** 시작할 때: 최근 N일 중 성공하지 않은 날짜를 오래된 것부터 채운다. */
    public void catchUp() {
        LocalDate last = yesterday();
        for (LocalDate d = last.minusDays(catchUpDays - 1L); !d.isAfter(last); d = d.plusDays(1)) {
            run(d, false);
            if (d.isBefore(last)) {
                recheck(d);
            }
        }
    }

    /** 다음 날 데이터 없이 성공한 날짜에 보류 건이 남아 있으면 한 번 다시 대조한다. */
    private void recheck(LocalDate date) {
        if (store.find(date).filter(r -> r.status().equals("SUCCESS")
                && !r.updatedAt().toLocalDate().isAfter(date.plusDays(1))
                && hasTentative(r.jobId())).isPresent()) {
            run(date, true);
        }
    }

    /**
     * 한 날짜를 대조한다. 실패는 기록만 하고 던지지 않는다.
     *
     * @return 이 호출이 실행을 맡았으면 true
     */
    public boolean run(LocalDate date, boolean recheck) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(SEOUL));
        if (!store.claim(date, recheck, now, now.minusHours(STALE_HOURS))) {
            return false;
        }
        Long previousJobId = store.find(date).map(ScheduledRun::jobId).orElse(null);
        try {
            // 유예가 있으면 앞날의 데이터도 필요하다. 뒷날은 이미 지난 날짜일 때만 받는다
            LocalDate from = graceMinutes > 0 ? date.minusDays(1) : date;
            LocalDate to = graceMinutes > 0 && date.isBefore(yesterday()) ? date.plusDays(1) : date;
            long payment = ingestService.ingest(UploadType.PAYMENT, from, to).batchId();
            long order = ingestService.ingest(UploadType.ORDER, from, to).batchId();
            JobResponse job = jobService.run(new JobRequest(payment, order, strategy, null, false,
                    date.toString(), date.toString(), graceMinutes));
            if (previousJobId != null && previousJobId != job.id()) {
                jobService.replace(previousJobId, job.id());
            }
            store.succeed(date, job.id(), now);
            log.info("[SCHEDULE] {} 대조 완료: Job #{}", date, job.id());
        } catch (RuntimeException e) {
            log.error("[SCHEDULE] {} 대조 실패", date, e);
            store.fail(date, e.getMessage(), now);
        }
        return true;
    }

    private boolean hasTentative(Long jobId) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM mismatch WHERE job_id = ? AND tentative = TRUE",
                Long.class, jobId);
        return n != null && n > 0;
    }
}
