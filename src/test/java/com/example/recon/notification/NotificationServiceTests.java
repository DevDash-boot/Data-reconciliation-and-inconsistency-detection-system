package com.example.recon.notification;

import com.example.recon.job.JobRequest;
import com.example.recon.job.ReconciliationJobService;
import com.example.recon.support.SampleUploads;
import com.example.recon.support.TestDb;
import com.example.recon.upload.UploadService;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 알림 규칙 (#82). 임계치: OPEN 3건, 금액 차이 합계 10 (SampleUploads 의 값과 정확히 같다) */
@SpringBootTest(properties = {"recon.notify.spike.count=3", "recon.notify.amount-gap=10"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class NotificationServiceTests {

    @Autowired UploadService uploadService;
    @Autowired ReconciliationJobService jobService;
    @Autowired NotificationService notificationService;
    @Autowired JdbcTemplate jdbc;
    @Autowired MeterRegistry registry;
    @Autowired MockMvc mvc;
    @MockitoBean Notifier notifier;

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
    }

    @Test
    @DisplayName("임계치와 같으면 알리고, 같은 Job·규칙은 한 번만. 전송이 실패해도 Job 은 성공이다")
    void thresholdsAndDedup() {
        when(notifier.channel()).thenReturn("log");
        doThrow(new IllegalStateException("down")).when(notifier).send(anyString());

        Long jobId = run();

        verify(notifier, timeout(5000)).send(contains("OPEN 3건"));
        verify(notifier, timeout(5000)).send(contains("금액 차이 합계 10"));
        assertThat(jobService.get(jobId).status()).isEqualTo("SUCCESS");

        notificationService.jobSucceeded(jobId);
        verify(notifier, after(500).times(2)).send(anyString());
        assertThat(jdbc.queryForList("SELECT message FROM notification_log", String.class))
                .hasSize(2).noneMatch(m -> m.contains("O-"));
        assertThat(registry.get("recon.mismatch.open").gauge().value()).isEqualTo(3);
        assertThat(registry.get("recon.job.duration").tag("status", "SUCCESS").timer().count()).isPositive();
    }

    @Test
    @DisplayName("임계치보다 하나 모자라면 알리지 않는다")
    void belowThreshold() {
        when(notifier.channel()).thenReturn("log");
        NotificationService strict = new NotificationService(jdbc, notifier, 4, 50, 10, 11, "http://x");
        Long jobId = run();
        verify(notifier, timeout(5000).times(2)).send(anyString());
        jdbc.update("DELETE FROM notification_log");
        org.mockito.Mockito.clearInvocations(notifier);

        strict.jobSucceeded(jobId);

        verify(notifier, never()).send(anyString());
    }

    @Test
    @DisplayName("직전 Job 보다 지정 비율 이상 늘면 알린다 (건수 임계치 미만이어도)")
    void increaseRate() {
        when(notifier.channel()).thenReturn("log");
        Long first = run();
        Long second = run();
        verify(notifier, timeout(5000).atLeast(4)).send(anyString());
        jdbc.update("DELETE FROM notification_log");
        jdbc.update("UPDATE reconciliation_job SET missing_in_a_count = 0, missing_in_b_count = 0, value_diff_count = 2 WHERE id = ?",
                first);
        org.mockito.Mockito.clearInvocations(notifier);

        new NotificationService(jdbc, notifier, 100, 50, 3, 1000, "http://x").jobSucceeded(second);

        verify(notifier).send(contains("직전 2건"));
    }

    @Test
    @DisplayName("Job 실패는 JOB_FAILED 한 번")
    void jobFailed() {
        when(notifier.channel()).thenReturn("log");
        notificationService.jobFailed(77);
        notificationService.jobFailed(77);
        assertThat(jdbc.queryForList("SELECT rule FROM notification_log", String.class))
                .isEqualTo(List.of("JOB_FAILED"));
        verify(notifier).send(contains("실행 실패"));
    }

    @Test
    @DisplayName("health 가 아닌 actuator 는 ADMIN 만")
    void actuatorNeedsAdmin() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/prometheus").with(user("u").roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    private Long run() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        return jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT")).id();
    }
}
