package com.example.recon.retention;

import com.example.recon.common.exception.ConflictException;
import com.example.recon.job.JobRequest;
import com.example.recon.job.JobResponse;
import com.example.recon.job.ReconciliationJobService;
import com.example.recon.metrics.ReconMetrics;
import com.example.recon.support.SampleUploads;
import com.example.recon.support.TestDb;
import com.example.recon.upload.UploadService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class SourceRetentionTests {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 0, 0);

    @Autowired UploadService uploadService;
    @Autowired ReconciliationJobService jobService;
    @Autowired JdbcTemplate jdbc;
    @Autowired ReconMetrics metrics;

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
    }

    private SourceRetentionService service(int days) {
        return new SourceRetentionService(jdbc, CLOCK, metrics, days);
    }

    private void age(LocalDateTime createdAt) {
        jdbc.update("UPDATE upload_batch SET created_at = ?", Timestamp.valueOf(createdAt));
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    @Test
    @DisplayName("정확히 N일은 남기고, 넘으면 원천 행만 지운다. 하루에 한 번만 실행한다")
    void boundary() {
        SampleUploads.upload(uploadService);
        age(NOW.minusDays(90));
        assertThat(service(90).purge(NOW.minusDays(90)).batches()).isZero();

        age(NOW.minusDays(90).minusSeconds(1));
        assertThat(service(90).runDaily()).get().extracting(SourceRetentionService.Result::batches,
                SourceRetentionService.Result::rows).containsExactly(2, 8L);
        assertThat(count("source_payment") + count("source_order")).isZero();
        assertThat(count("upload_batch")).isEqualTo(2);
        assertThat(service(90).runDaily()).isEmpty();
        assertThat(service(0).runDaily()).isEmpty();
    }

    @Test
    @DisplayName("OPEN 불일치가 남은 배치는 지키고, 처리 후 정리되며 재실행은 409 다")
    void openMismatchKeepsRows() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        JobResponse job = jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), null));
        age(NOW.minusDays(100));

        assertThat(service(90).purge(NOW.minusDays(90)).batches()).isZero();

        jdbc.update("UPDATE mismatch SET status = 'IGNORED'");
        assertThat(service(90).purge(NOW.minusDays(90)).batches()).isEqualTo(2);
        assertThat(count("mismatch")).isEqualTo(SampleUploads.TOTAL_MISMATCHES);
        assertThat(count("reconciliation_job")).isEqualTo(1);
        assertThat(jobService.get(job.id()).status()).isEqualTo("SUCCESS");
        assertThatThrownBy(() -> jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), null)))
                .isInstanceOf(ConflictException.class).hasMessageContaining("정리");
    }

    @Test
    @DisplayName("정리한 뒤 같은 파일을 다시 올리면 원천 행이 있는 새 배치가 생긴다")
    void reuploadAfterPurge() {
        SampleUploads.Batches first = SampleUploads.upload(uploadService);
        age(NOW.minusDays(100));
        service(90).purge(NOW.minusDays(90));

        SampleUploads.Batches again = SampleUploads.upload(uploadService);

        assertThat(again.paymentBatchId()).isNotEqualTo(first.paymentBatchId());
        assertThat(count("source_payment") + count("source_order")).isEqualTo(8);
    }
}
