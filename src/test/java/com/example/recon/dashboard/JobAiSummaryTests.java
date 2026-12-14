package com.example.recon.dashboard;

import com.example.recon.ai.AiCallException;
import com.example.recon.ai.AiClient;
import com.example.recon.ai.AiUnavailableException;
import com.example.recon.common.exception.BadRequestException;
import com.example.recon.job.JobRequest;
import com.example.recon.job.ReconciliationJobService;
import com.example.recon.support.SampleUploads;
import com.example.recon.support.TestDb;
import com.example.recon.upload.UploadService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 대조 Job AI 요약 (#68). AiClient 는 mock. 자동 생성(auto)은 기본값 false 상태. */
@SpringBootTest
@ActiveProfiles("test")
class JobAiSummaryTests {

    private static final JobSummaryResult RESULT = new JobSummaryResult(
            "불일치 3건, 유형이 고르게 나왔습니다.", "결제 누락, 주문 누락, 금액 차이가 1건씩입니다.",
            List.of("VALUE_DIFF 1건의 금액 차이를 확인하세요", " ", "MISSING_IN_B 를 확인하세요",
                    "세 번째", "네 번째는 잘린다"));

    @MockitoBean AiClient aiClient;
    @Autowired JobAiSummaryService summaryService;
    @Autowired JobAiSummaryRepository summaryRepository;
    @Autowired UploadService uploadService;
    @Autowired ReconciliationJobService jobService;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        TestDb.clean(jdbc);
        // 화면 로그인 요청처럼 CSRF 토큰을 붙인다 (#116)
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .build();
        when(aiClient.isEnabled()).thenReturn(true);
        when(aiClient.ask(anyString(), anyString(), eq(JobSummaryResult.class))).thenReturn(RESULT);
    }

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
    }

    private Long runJob() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        return jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT")).id();
    }

    private String capturedPrompt() {
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(aiClient, org.mockito.Mockito.atLeastOnce()).ask(anyString(), prompt.capture(), eq(JobSummaryResult.class));
        return prompt.getValue();
    }

    @Test
    @DisplayName("첫 Job: 직전 Job 없이 서버가 계산한 숫자만 넘기고, 확인할 것은 빈 값 빼고 3개까지 저장")
    void firstJob() {
        Long jobId = runJob();

        JobAiSummaryResponse res = summaryService.generate(jobId, false, "admin");

        assertThat(res.previousJobId()).isNull();
        assertThat(res.headline()).isEqualTo(RESULT.headline());
        assertThat(res.watchPoints()).containsExactly(
                "VALUE_DIFF 1건의 금액 차이를 확인하세요", "MISSING_IN_B 를 확인하세요", "세 번째");
        assertThat(capturedPrompt())
                .startsWith("<job_facts>")
                .contains("current_job: id=" + jobId, "previous_job: 없음",
                        "MISSING_IN_A=1", "MISSING_IN_B=1", "VALUE_DIFF=1", "mismatches=" + SampleUploads.TOTAL_MISMATCHES,
                        "mismatch_status (current_job): OPEN=3 RESOLVED=0 IGNORED=0")
                .doesNotContain("delta");
    }

    @Test
    @DisplayName("두 번째 Job: 직전 성공 Job 과 비교한 증감(delta)을 서버가 계산해서 넘긴다")
    void comparesWithPrevious() {
        Long first = runJob();
        Long second = runJob();

        JobAiSummaryResponse res = summaryService.generate(second, false, "admin");

        assertThat(res.previousJobId()).isEqualTo(first);
        assertThat(capturedPrompt())
                .contains("previous_job: id=" + first, "delta (current - previous):", "  mismatches: 0",
                        "  VALUE_DIFF: 0");
    }

    @Test
    @DisplayName("저장된 요약은 다시 부르지 않고, refresh 일 때만 다시 만든다")
    void cachedUnlessRefresh() {
        Long jobId = runJob();
        summaryService.generate(jobId, false, "admin");
        summaryService.generate(jobId, false, "admin");
        verify(aiClient, times(1)).ask(anyString(), anyString(), any());

        summaryService.generate(jobId, true, "admin");
        verify(aiClient, times(2)).ask(anyString(), anyString(), any());
        assertThat(summaryRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("AI 실패: 예외를 알리고 저장하지 않는다. 꺼져 있으면 AiUnavailableException")
    void failures() {
        Long jobId = runJob();
        when(aiClient.ask(anyString(), anyString(), eq(JobSummaryResult.class)))
                .thenThrow(new AiCallException("AI 호출에 실패했습니다"));
        assertThatThrownBy(() -> summaryService.generate(jobId, false, "admin")).isInstanceOf(AiCallException.class);
        assertThat(summaryRepository.count()).isZero();

        when(aiClient.isEnabled()).thenReturn(false);
        assertThatThrownBy(() -> summaryService.generate(jobId, false, "admin"))
                .isInstanceOf(AiUnavailableException.class);
    }

    @Test
    @DisplayName("성공하지 않은 Job 은 요약할 수 없다")
    void onlySuccessJobs() {
        Long jobId = runJob();
        jdbc.update("UPDATE reconciliation_job SET status = 'FAILED', active_key = NULL WHERE id = ?", jobId);

        assertThatThrownBy(() -> summaryService.generate(jobId, false, "admin"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("auto=false(기본)면 Job 이 끝나도 AI 를 부르지 않는다")
    void noAutoByDefault() {
        runJob();
        verify(aiClient, times(0)).ask(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("API 권한과 대시보드 카드")
    void apiAndDashboard() throws Exception {
        Long jobId = runJob();
        String url = "/api/jobs/" + jobId + "/ai-summary";

        mvc.perform(get(url).with(user("u").roles("USER"))).andExpect(status().isNoContent());
        mvc.perform(post(url).with(user("u").roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(post(url).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.headline").value(RESULT.headline()))
                .andExpect(jsonPath("$.aiGenerated").value(true));
        mvc.perform(get("/api/jobs/999999/ai-summary").with(user("u").roles("USER")))
                .andExpect(status().isNotFound());

        String html = mvc.perform(get("/dashboard").with(user("u").roles("USER")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("Job #" + jobId + " AI 요약", RESULT.headline());
        assertThat(html).doesNotContain("다시 요약");   // 생성 버튼은 ADMIN 에게만 (#98)
        assertThat(mvc.perform(get("/dashboard").with(user("admin").roles("ADMIN")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("다시 요약");

        // 없는 Job 번호로 열어도 대시보드는 열린다
        mvc.perform(get("/dashboard?jobId=999999").with(user("u").roles("USER"))).andExpect(status().isOk());
    }
}
