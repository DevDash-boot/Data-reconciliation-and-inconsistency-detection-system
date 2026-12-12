package com.example.recon.job;

import com.example.recon.common.exception.BadRequestException;
import com.example.recon.common.exception.NotFoundException;
import com.example.recon.mismatch.MismatchRepository;
import com.example.recon.support.TestCsv;
import com.example.recon.support.TestDb;
import com.example.recon.upload.UploadResult;
import com.example.recon.upload.UploadService;
import com.example.recon.upload.UploadType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import com.example.recon.common.exception.JobFailedException;
import com.example.recon.mismatch.MismatchBatchWriter;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class ReconciliationJobServiceTests {

    @Autowired UploadService uploadService;
    @Autowired ReconciliationJobService jobService;
    @Autowired MismatchRepository mismatchRepository;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean MismatchBatchWriter mismatchWriter;

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
    }

    private UploadResult[] uploadSample() {
        UploadResult a = uploadService.upload(UploadType.PAYMENT, "a.csv", TestCsv.stream(TestCsv.payments(
                "imp_1,O-1,100,paid,2026-11-01T10:00:00",     // 정상
                "imp_2,O-2,100,paid,2026-11-01T10:00:00",     // MISSING_IN_B
                "imp_3,O-3,100,paid,2026-11-01T10:00:00",     // VALUE_DIFF
                "imp_4,O-4,100,ready,2026-11-01T10:00:00")));  // 범위 밖 (제외)
        UploadResult b = uploadService.upload(UploadType.ORDER, "b.csv", TestCsv.stream(TestCsv.orders(
                "O-1,100,PAID,2026-11-01T10:00:00",
                "O-3,90,PAID,2026-11-01T10:00:00",
                "O-5,100,PAID,2026-11-01T10:00:00",           // MISSING_IN_A
                "O-6,100,PENDING,2026-11-01T10:00:00")));      // 범위 밖 (제외)
        return new UploadResult[]{a, b};
    }

    @Test
    @DisplayName("대조를 실행하면 유형별 결과가 저장되고 Job 요약이 채워진다")
    void runStoresResults() {
        UploadResult[] up = uploadSample();

        JobResponse r = jobService.run(JobRequest.of(up[0].batchId(), up[1].batchId(), "EXACT"));

        assertThat(r.status()).isEqualTo("SUCCESS");
        assertThat(r.totalA()).isEqualTo(3);
        assertThat(r.totalB()).isEqualTo(3);
        assertThat(r.excludedA()).isEqualTo(1);
        assertThat(r.excludedB()).isEqualTo(1);
        assertThat(r.missingInA()).isEqualTo(1);
        assertThat(r.missingInB()).isEqualTo(1);
        assertThat(r.valueDiff()).isEqualTo(1);
        assertThat(r.duplicate()).isZero();
        assertThat(mismatchRepository.findByJobId(r.id())).hasSize(3);
    }

    @Test
    @DisplayName("대조 기간: 경계 안의 행만 대조하고, 기간이 다르면 다른 Job 이다 (#77)")
    void runWithPeriod() {
        UploadResult a = uploadService.upload(UploadType.PAYMENT, "a.csv", TestCsv.stream(TestCsv.payments(
                "imp_1,O-1,100,paid,2026-10-31T23:59:59",     // 기간 밖
                "imp_2,O-2,100,paid,2026-11-01T00:00:00",     // 포함
                "imp_3,O-3,100,paid,2026-11-01T23:59:59",     // 포함, MISSING_IN_B
                "imp_4,O-4,100,paid,2026-11-02T00:00:00")));  // 기간 밖
        UploadResult b = uploadService.upload(UploadType.ORDER, "b.csv", TestCsv.stream(TestCsv.orders(
                "O-2,100,PAID,2026-11-01T00:00:00",
                "O-5,100,PAID,2026-11-02T00:00:00")));        // 기간 밖

        JobRequest request = new JobRequest(a.batchId(), b.batchId(), "EXACT", null, null,
                "2026-11-01", "2026-11-01");
        JobResponse r = jobService.run(request);

        assertThat(r.totalA()).isEqualTo(2);
        assertThat(r.totalB()).isEqualTo(1);
        assertThat(r.outOfPeriodA()).isEqualTo(2);
        assertThat(r.outOfPeriodB()).isEqualTo(1);
        assertThat(r.missingInB()).isEqualTo(1);
        assertThat(r.missingInA()).isZero();
        assertThat(r.periodFrom()).hasToString("2026-11-01");
        assertThat(jobService.run(request).reused()).isTrue();

        JobResponse whole = jobService.run(JobRequest.of(a.batchId(), b.batchId(), "EXACT"));
        assertThat(whole.id()).isNotEqualTo(r.id());
        assertThat(whole.totalA()).isEqualTo(4);
        assertThat(whole.outOfPeriodA()).isZero();
    }

    @Test
    @DisplayName("기간이 한쪽만 있거나, 형식이 틀리거나, 앞뒤가 바뀌면 400")
    void invalidPeriod() {
        UploadResult[] up = uploadSample();
        for (String[] period : new String[][]{
                {"2026-11-01", null}, {null, "2026-11-01"}, {"2026/11/01", "2026-11-01"}, {"2026-11-02", "2026-11-01"}}) {
            assertThatThrownBy(() -> jobService.run(new JobRequest(up[0].batchId(), up[1].batchId(), "EXACT",
                    null, null, period[0], period[1]))).isInstanceOf(BadRequestException.class);
        }
    }

    @Test
    @DisplayName("저장된 Job 을 조회할 수 있다")
    void getJob() {
        UploadResult[] up = uploadSample();
        JobResponse r = jobService.run(JobRequest.of(up[0].batchId(), up[1].batchId(), null));

        JobResponse found = jobService.get(r.id());

        assertThat(found.strategy()).isEqualTo("EXACT");
        assertThat(found.status()).isEqualTo("SUCCESS");
    }

    @Test
    @DisplayName("존재하지 않는 배치면 404")
    void unknownBatch() {
        assertThatThrownBy(() -> jobService.run(JobRequest.of(9999L, 9998L, "EXACT")))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("결제 자리에 주문 배치를 넣으면 400")
    void wrongBatchType() {
        UploadResult[] up = uploadSample();

        assertThatThrownBy(() -> jobService.run(JobRequest.of(up[1].batchId(), up[0].batchId(), "EXACT")))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("모르는 전략이면 400 이고 Job 이 만들어지지 않는다")
    void unknownStrategy() {
        UploadResult[] up = uploadSample();

        assertThatThrownBy(() -> jobService.run(JobRequest.of(up[0].batchId(), up[1].batchId(), "FUZZY")))
                .isInstanceOf(BadRequestException.class);
        assertThat(jobService.list()).isEmpty();
    }

    @Test
    @DisplayName("저장 중 예외가 나면 Job 은 FAILED 로 남고 불일치는 하나도 저장되지 않는다")
    void failureLeavesFailedJobAndNoPartialResults() {
        UploadResult[] up = uploadSample();
        doAnswer(inv -> {
            inv.callRealMethod();                        // 먼저 실제로 저장한 뒤
            throw new IllegalStateException("boom");    // 예외를 던진다 -> 롤백되어야 한다
        }).when(mismatchWriter).insertAll(anyLong(), anyList());

        assertThatThrownBy(() -> jobService.run(JobRequest.of(up[0].batchId(), up[1].batchId(), "EXACT")))
            .isInstanceOf(JobFailedException.class)
            .satisfies(e -> {
                Long jobId = ((JobFailedException) e).getJobId();
                JobResponse failed = jobService.get(jobId);

                assertThat(failed.status()).isEqualTo("FAILED");
                assertThat(failed.errorMessage()).contains("boom");
                assertThat(mismatchRepository.findByJobId(jobId)).isEmpty();
            });
    }

    @Test
    @DisplayName("graceMinutes: 기간 끝의 짝 없는 건은 보류로 저장되고, 기간 없이 쓰면 거절한다 (#83)")
    void graceMarksTentative() {
        Long a = uploadService.upload(com.example.recon.upload.UploadType.PAYMENT, "a.csv",
                com.example.recon.support.TestCsv.stream(com.example.recon.support.TestCsv.payments(
                        "imp_1,O-1,100,paid,2026-11-01T23:50:00")), null, true).batchId();
        Long b = uploadService.upload(com.example.recon.upload.UploadType.ORDER, "b.csv",
                com.example.recon.support.TestCsv.stream(com.example.recon.support.TestCsv.orders(
                        "O-2,100,PAID,2026-11-01T12:00:00")), null, true).batchId();

        JobResponse job = jobService.run(new JobRequest(a, b, null, null, null, "2026-11-01", "2026-11-01", 30));

        assertThat(job.graceMinutes()).isEqualTo(30);
        assertThat(jdbc.queryForList("SELECT match_key FROM mismatch WHERE job_id = ? AND tentative = TRUE",
                String.class, job.id())).containsExactly("O-1");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> jobService.run(new JobRequest(a, b, null, null, null, null, null, 30)))
                .isInstanceOf(com.example.recon.common.exception.BadRequestException.class);
    }
}
