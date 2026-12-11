package com.example.recon.job;

import com.example.recon.common.exception.BadRequestException;
import com.example.recon.common.exception.ConflictException;
import com.example.recon.common.exception.JobFailedException;
import com.example.recon.dashboard.DashboardService;
import com.example.recon.mismatch.ActorType;
import com.example.recon.mismatch.MismatchBatchWriter;
import com.example.recon.mismatch.MismatchQueryService;
import com.example.recon.mismatch.MismatchSearchCriteria;
import com.example.recon.mismatch.MismatchStatusService;
import com.example.recon.support.SampleUploads;
import com.example.recon.support.TestDb;
import com.example.recon.upload.UploadBatchRepository;
import com.example.recon.upload.UploadService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;

@SpringBootTest
@ActiveProfiles("test")
class JobIdempotencyTests {

    @Autowired UploadService uploadService;
    @Autowired ReconciliationJobService jobService;
    @Autowired ReconciliationJobRepository jobRepository;
    @Autowired UploadBatchRepository batchRepository;
    @Autowired JdbcTemplate jdbc;
    @Autowired MismatchStatusService statusService;
    @Autowired MismatchQueryService queryService;
    @Autowired DashboardService dashboardService;
    @MockitoSpyBean MismatchBatchWriter mismatchWriter;

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
    }

    private long count(String sql) {
        Long n = jdbc.queryForObject(sql, Long.class);
        return n == null ? 0 : n;
    }

    @Test
    @DisplayName("같은 요청을 3번 보내도 Job 은 1개, 불일치 건수는 그대로다")
    void sameRequestThreeTimes() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        JobRequest req = JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT");

        JobResponse first = jobService.run(req);
        JobResponse second = jobService.run(req);
        JobResponse third = jobService.run(req);

        assertThat(first.reused()).isFalse();
        assertThat(second.reused()).isTrue();
        assertThat(third.id()).isEqualTo(first.id());
        assertThat(count("SELECT COUNT(*) FROM reconciliation_job")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM mismatch")).isEqualTo(SampleUploads.TOTAL_MISMATCHES);
    }

    @Test
    @DisplayName("force 재실행: 기존 Job·이력은 남고, 같은 키·유형의 처리 상태를 이어받는다 (#80)")
    void forceSupersedesAndInherits() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        JobResponse first = jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT"));
        statusService.change(mismatchId(first.id(), "O-2"), "IGNORED", "테스트 주문", "TEST_ORDER", "kim");

        JobResponse forced = jobService.run(
                new JobRequest(b.paymentBatchId(), b.orderBatchId(), "EXACT", null, true));

        assertThat(forced.reused()).isFalse();
        assertThat(forced.id()).isNotEqualTo(first.id());
        assertThat(jobService.get(first.id()).status()).isEqualTo("SUPERSEDED");
        assertThat(jobService.get(first.id()).supersededByJobId()).isEqualTo(forced.id());
        assertThat(jobService.list()).extracting(JobResponse::id).containsExactly(forced.id());
        assertThat(jobService.list(true)).hasSize(2);

        Long inherited = mismatchId(forced.id(), "O-2");
        assertThat(jdbc.queryForObject("SELECT status FROM mismatch WHERE id = ?", String.class, inherited))
                .isEqualTo("IGNORED");
        assertThat(jdbc.queryForObject("SELECT resolved_by FROM mismatch WHERE id = ?", String.class, inherited))
                .isEqualTo("kim");
        assertThat(jdbc.queryForObject("SELECT reason FROM mismatch WHERE id = ?", String.class, inherited))
                .isEqualTo("TEST_ORDER");
        assertThat(statusService.history(inherited)).singleElement().satisfies(h -> {
            assertThat(h.actorType()).isEqualTo(ActorType.SYSTEM);
            assertThat(h.reason()).hasToString("TEST_ORDER");
        });
        assertThat(count("SELECT COUNT(*) FROM mismatch_status_history")).isEqualTo(2);

        // 검색·대시보드 기본값은 대체된 Job 을 뺀다
        MismatchSearchCriteria all = new MismatchSearchCriteria(null, null, null, null);
        assertThat(queryService.search(all, 0, 20).totalElements()).isEqualTo(SampleUploads.TOTAL_MISMATCHES);
        assertThat(dashboardService.summary(null).total()).isEqualTo(SampleUploads.TOTAL_MISMATCHES);
        assertThat(dashboardService.summary(null, true).total()).isEqualTo(2 * SampleUploads.TOTAL_MISMATCHES);

        // 대체된 Job 의 불일치는 바꿀 수 없다
        Long old = mismatchId(first.id(), "O-3");
        assertThatThrownBy(() -> statusService.change(old, "RESOLVED", null, "kim"))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    @DisplayName("유형이 바뀐 키는 이어받지 않고 OPEN 이다")
    void changedTypeStaysOpen() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        JobResponse first = jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT"));
        Long id = mismatchId(first.id(), "O-2");
        statusService.change(id, "RESOLVED", null, "kim");
        jdbc.update("UPDATE mismatch SET type = 'VALUE_DIFF' WHERE id = ?", id);

        JobResponse forced = jobService.run(
                new JobRequest(b.paymentBatchId(), b.orderBatchId(), "EXACT", null, true));

        assertThat(jdbc.queryForObject("SELECT status FROM mismatch WHERE id = ?", String.class,
                mismatchId(forced.id(), "O-2"))).isEqualTo("OPEN");
    }

    @Test
    @DisplayName("재실행이 실패하면 기존 Job 이 SUCCESS 로 돌아온다")
    void failedRerunRestoresPreviousJob() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        JobRequest req = JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT");
        JobResponse first = jobService.run(req);
        doThrow(new IllegalStateException("boom")).when(mismatchWriter).insertAll(anyLong(), anyList());

        assertThatThrownBy(() -> jobService.run(
                new JobRequest(b.paymentBatchId(), b.orderBatchId(), "EXACT", null, true)))
                .isInstanceOf(JobFailedException.class);

        ReconciliationJob restored = jobRepository.findById(first.id()).orElseThrow();
        assertThat(restored.getStatus()).isEqualTo(JobStatus.SUCCESS);
        assertThat(restored.getActiveKey()).isNotNull();
        assertThat(restored.getSupersededByJobId()).isNull();
        assertThat(jobService.run(req).id()).isEqualTo(first.id());
    }

    @Test
    @DisplayName("재실행 도중 서버가 죽으면 시작할 때 기존 Job 을 되돌린다")
    void recoveryRestoresSupersededJob() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        JobResponse first = jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT"));
        JobResponse second = jobService.run(
                new JobRequest(b.paymentBatchId(), b.orderBatchId(), "EXACT", null, true));
        jdbc.update("UPDATE reconciliation_job SET status = 'RUNNING' WHERE id = ?", second.id());

        new JobRecovery(jdbc).run((ApplicationArguments) null);

        assertThat(jobService.get(second.id()).status()).isEqualTo("FAILED");
        assertThat(jobService.get(first.id()).status()).isEqualTo("SUCCESS");
        assertThat(jobRepository.findById(first.id()).orElseThrow().getActiveKey()).isNotNull();
    }

    @Test
    @DisplayName("삭제는 confirm 이 맞아야 하고, 결과와 이력까지 지운다")
    void deleteRequiresConfirm() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        JobResponse job = jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT"));

        assertThatThrownBy(() -> jobService.delete(job.id(), null)).isInstanceOf(BadRequestException.class);
        jobService.delete(job.id(), job.id());

        assertThat(count("SELECT COUNT(*) FROM reconciliation_job")).isZero();
        assertThat(count("SELECT COUNT(*) FROM mismatch")).isZero();
    }

    private Long mismatchId(Long jobId, String key) {
        return jdbc.queryForObject("SELECT id FROM mismatch WHERE job_id = ? AND match_key = ?",
                Long.class, jobId, key);
    }

    @Test
    @DisplayName("전략이 다르면 다른 Job 이다")
    void differentStrategyIsDifferentJob() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);

        JobResponse exact = jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT"));
        JobResponse amountOnly = jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "AMOUNT_ONLY"));

        assertThat(amountOnly.id()).isNotEqualTo(exact.id());
        assertThat(count("SELECT COUNT(*) FROM reconciliation_job")).isEqualTo(2);
    }

    @Test
    @DisplayName("실패한 Job 이 있어도 같은 요청으로 다시 실행할 수 있다")
    void failedJobCanBeRerun() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        ReconciliationJob failed = jobRepository.save(ReconciliationJob.builder()
                .paymentBatch(batchRepository.getReferenceById(b.paymentBatchId()))
                .orderBatch(batchRepository.getReferenceById(b.orderBatchId()))
                .strategy("EXACT").jobKey(b.paymentBatchId() + ":" + b.orderBatchId() + ":EXACT").build());
        failed.markFailed("boom");
        jobRepository.save(failed);

        JobResponse rerun = jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT"));

        assertThat(rerun.status()).isEqualTo("SUCCESS");
        assertThat(count("SELECT COUNT(*) FROM reconciliation_job")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM reconciliation_job WHERE active_key IS NOT NULL")).isEqualTo(1);
    }

    @Test
    @DisplayName("이미 RUNNING 인 동일 Job 이 있으면 409 (ConflictException)")
    void runningJobBlocksSameRequest() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        ReconciliationJob running = jobRepository.save(ReconciliationJob.builder()
                .paymentBatch(batchRepository.getReferenceById(b.paymentBatchId()))
                .orderBatch(batchRepository.getReferenceById(b.orderBatchId()))
                .strategy("EXACT").jobKey(b.paymentBatchId() + ":" + b.orderBatchId() + ":EXACT").build());
        running.markRunning();
        jobRepository.save(running);

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT")))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    @DisplayName("동시에 같은 요청 2개가 와도 성공 Job 은 하나, 불일치는 중복되지 않는다")
    void concurrentSameRequests() throws Exception {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        JobRequest req = JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Object> task = () -> {
            ready.countDown();
            start.await();
            try {
                return jobService.run(req);
            } catch (ConflictException e) {
                return e;   // 동시 실행 방지로 거절된 쪽
            }
        };
        List<Future<Object>> futures = new ArrayList<>();
        futures.add(pool.submit(task));
        futures.add(pool.submit(task));
        ready.await();
        start.countDown();

        int succeeded = 0;
        for (Future<Object> f : futures) {
            Object r = f.get(60, TimeUnit.SECONDS);
            if (r instanceof JobResponse) {
                succeeded++;
            }
        }
        pool.shutdown();

        assertThat(succeeded).isGreaterThan(0);
        assertThat(count("SELECT COUNT(*) FROM reconciliation_job WHERE active_key IS NOT NULL")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM mismatch")).isEqualTo(SampleUploads.TOTAL_MISMATCHES);
    }

    @Test
    @DisplayName("서버 재시작 시 RUNNING 으로 남은 Job 은 FAILED 로 정리된다")
    void recoveryCleansStaleRunningJobs() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        ReconciliationJob stale = jobRepository.save(ReconciliationJob.builder()
                .paymentBatch(batchRepository.getReferenceById(b.paymentBatchId()))
                .orderBatch(batchRepository.getReferenceById(b.orderBatchId()))
                .strategy("EXACT").jobKey("x:y:EXACT").build());
        stale.markRunning();
        jobRepository.save(stale);

        new JobRecovery(jdbc).run((ApplicationArguments) null);

        ReconciliationJob after = jobRepository.findById(stale.getId()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(JobStatus.FAILED);
        assertThat(after.getActiveKey()).isNull();
    }
}
