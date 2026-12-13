package com.example.recon.schedule;

import com.example.recon.ingest.IngestFailedException;
import com.example.recon.ingest.IngestService;
import com.example.recon.job.ReconciliationJobService;
import com.example.recon.support.TestCsv;
import com.example.recon.support.TestDb;
import com.example.recon.upload.UploadService;
import com.example.recon.upload.UploadType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
class DailyReconServiceTests {

    /** UTC 11-09 18:00 = 서울 11-10 03:00 → 대상은 11-09 */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-09T18:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate NOV9 = LocalDate.of(2026, 11, 9);

    @Autowired ScheduledRunStore store;
    @Autowired ReconciliationJobService jobService;
    @Autowired UploadService uploadService;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
    }

    private IngestService ingest() {
        IngestService ingest = mock(IngestService.class);
        when(ingest.ingest(any(), any(), any())).thenAnswer(call -> {
            UploadType type = call.getArgument(0);
            LocalDate to = call.getArgument(2);
            String csv = type == UploadType.PAYMENT
                    ? TestCsv.payments("imp_1,O-1,100,paid," + to + "T10:00:00")
                    : TestCsv.orders("O-1,100,PAID," + to + "T10:00:00");
            return uploadService.upload(type, "f.csv", TestCsv.stream(csv));
        });
        return ingest;
    }

    private DailyReconService service(IngestService ingest) {
        return new DailyReconService(store, ingest, jobService, jdbc, CLOCK, "EXACT", 0, 3);
    }

    @Test
    @DisplayName("대상 날짜는 서울 기준 어제이고, 성공한 날짜는 다시 돌지 않는다")
    void runsYesterdayOnce() {
        DailyReconService service = service(ingest());

        service.runDaily();

        assertThat(service.yesterday()).isEqualTo(NOV9);
        assertThat(store.find(NOV9)).get().extracting(ScheduledRun::status).isEqualTo("SUCCESS");
        assertThat(service.run(NOV9, false)).isFalse();
    }

    @Test
    @DisplayName("실패한 날짜와 빠진 날짜는 따라잡기에서 채워진다")
    void catchUpFillsMissingDays() {
        IngestService broken = mock(IngestService.class);
        when(broken.ingest(any(), any(), any())).thenThrow(new IngestFailedException("수집 실패"));
        service(broken).run(NOV9, false);
        assertThat(store.find(NOV9)).get().extracting(ScheduledRun::status, ScheduledRun::lastError)
                .containsExactly("FAILED", "수집 실패");

        service(ingest()).catchUp();

        assertThat(store.between(NOV9.minusDays(5), NOV9))
                .extracting(ScheduledRun::runDate, ScheduledRun::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(NOV9.minusDays(2), "SUCCESS"),
                        org.assertj.core.groups.Tuple.tuple(NOV9.minusDays(1), "SUCCESS"),
                        org.assertj.core.groups.Tuple.tuple(NOV9, "SUCCESS"));
    }

    @Test
    @DisplayName("동시에 실행해도 같은 날짜는 한 번만 맡는다")
    void onlyOneClaims() throws Exception {
        DailyReconService service = service(ingest());
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return service.run(NOV9, false);
                }));
            }
            start.countDown();
            int claimed = 0;
            for (Future<Boolean> f : futures) {
                claimed += f.get() ? 1 : 0;
            }
            assertThat(claimed).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("보류 건이 있던 날짜를 다시 대조하면 이전 Job 은 대체되고 남은 불일치는 한 번만 보인다")
    void recheckReplacesPreviousJob() {
        IngestService ingest = mock(IngestService.class);
        when(ingest.ingest(any(), any(), any())).thenAnswer(call -> {
            UploadType type = call.getArgument(0);
            boolean nextDay = NOV9.equals(call.getArgument(2));
            String csv = type == UploadType.PAYMENT
                    ? TestCsv.payments(nextDay ? "imp_1,O-LATE,100,paid,2026-11-09T00:05:00"
                            : "imp_0,O-OK,100,paid,2026-11-08T10:00:00",
                            "imp_0,O-OK,100,paid,2026-11-08T10:00:00")
                    : TestCsv.orders("O-OK,100,PAID,2026-11-08T10:00:00",
                            "O-LATE,100,PAID,2026-11-08T23:50:00", "O-GONE,100,PAID,2026-11-08T12:00:00");
            return uploadService.upload(type, "f.csv", TestCsv.stream(csv));
        });
        Clock dayBefore = Clock.fixed(Instant.parse("2026-11-08T18:00:00Z"), ZoneOffset.UTC);
        new DailyReconService(store, ingest, jobService, jdbc, dayBefore, "EXACT", 30, 3).runDaily();
        long first = store.find(NOV9.minusDays(1)).orElseThrow().jobId();

        new DailyReconService(store, ingest, jobService, jdbc, CLOCK, "EXACT", 30, 3).runDaily();
        long second = store.find(NOV9.minusDays(1)).orElseThrow().jobId();

        assertThat(second).isNotEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT status FROM reconciliation_job WHERE id = ?", String.class, first))
                .isEqualTo("SUPERSEDED");
        assertThat(jdbc.queryForList("SELECT m.match_key FROM mismatch m JOIN reconciliation_job j ON j.id = m.job_id "
                + "WHERE j.status = 'SUCCESS' AND j.period_from = '2026-11-08' AND m.status = 'OPEN'", String.class))
                .containsExactly("O-GONE");
    }
}
