package com.example.recon.dashboard;

import com.example.recon.ai.AiCallException;
import com.example.recon.ai.AiClient;
import com.example.recon.job.JobRequest;
import com.example.recon.job.JobResponse;
import com.example.recon.job.ReconciliationJobService;
import com.example.recon.support.SampleUploads;
import com.example.recon.support.TestDb;
import com.example.recon.upload.UploadService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** recon.ai.job-summary.auto=true: Job 성공 후 비동기로 요약을 만든다. (#68) */
@SpringBootTest(properties = "recon.ai.job-summary.auto=true")
@ActiveProfiles("test")
class JobAiSummaryAutoTests {

    @MockitoBean AiClient aiClient;
    @Autowired UploadService uploadService;
    @Autowired ReconciliationJobService jobService;
    @Autowired JobAiSummaryRepository summaryRepository;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        TestDb.clean(jdbc);
        when(aiClient.isEnabled()).thenReturn(true);
    }

    @AfterEach
    void cleanUp() throws InterruptedException {
        Thread.sleep(200);   // 비동기 요약이 끝난 뒤 지운다
        TestDb.clean(jdbc);
    }

    private JobResponse runJob() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        return jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT"));
    }

    @Test
    @DisplayName("Job 이 성공하면 요약이 자동으로 저장된다")
    void autoSummary() {
        when(aiClient.ask(anyString(), anyString(), eq(JobSummaryResult.class)))
                .thenReturn(new JobSummaryResult("자동 요약", "내용", List.of()));

        JobResponse job = runJob();

        verify(aiClient, timeout(5000)).ask(anyString(), anyString(), eq(JobSummaryResult.class));
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(5))
                .until(() -> summaryRepository.findByJobId(job.id()).isPresent());
    }

    @Test
    @DisplayName("자동 요약이 실패해도 Job 은 SUCCESS 그대로다")
    void failureDoesNotAffectJob() {
        when(aiClient.ask(anyString(), anyString(), eq(JobSummaryResult.class)))
                .thenThrow(new AiCallException("AI 호출에 실패했습니다"));

        JobResponse job = runJob();

        assertThat(job.status()).isEqualTo("SUCCESS");
        verify(aiClient, timeout(5000)).ask(anyString(), anyString(), eq(JobSummaryResult.class));
        assertThat(jobService.get(job.id()).status()).isEqualTo("SUCCESS");
        assertThat(summaryRepository.findByJobId(job.id())).isEmpty();
    }
}
