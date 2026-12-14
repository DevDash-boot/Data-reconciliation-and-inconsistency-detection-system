package com.example.recon.mismatch;

import com.example.recon.ai.AiCallException;
import com.example.recon.ai.AiClient;
import com.example.recon.ai.AiUnavailableException;
import com.example.recon.common.exception.NotFoundException;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 불일치 AI 원인 분석 (#67). AiClient 는 mock 이라 네트워크를 쓰지 않는다. */
@SpringBootTest
@ActiveProfiles("test")
class MismatchAnalysisTests {

    private static final MismatchAnalysisResult RESULT = new MismatchAnalysisResult(
            "부분 환불이 주문에 반영되지 않은 것으로 보입니다.", "결제 50000, 주문 45000",
            AiRecommendation.RESOLVED, AiConfidence.MEDIUM);

    @MockitoBean AiClient aiClient;
    @Autowired MismatchAnalysisService analysisService;
    @Autowired MismatchAiAnalysisRepository analysisRepository;
    @Autowired MismatchRepository mismatchRepository;
    @Autowired UploadService uploadService;
    @Autowired ReconciliationJobService jobService;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;

    private Mismatch valueDiff;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        TestDb.clean(jdbc);
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        Long jobId = jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT")).id();
        valueDiff = mismatchRepository.findByJobId(jobId).stream()
                .filter(m -> m.getType() == MismatchType.VALUE_DIFF).findFirst().orElseThrow();
        // 화면 로그인 요청처럼 CSRF 토큰을 붙인다 (#116)
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .build();
        when(aiClient.isEnabled()).thenReturn(true);
    }

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
    }

    @Test
    @DisplayName("분석하면 AI 결과를 저장하고, 프롬프트에 유형과 diff 가 데이터 태그 안에 들어간다")
    void analyzeSavesResult() {
        when(aiClient.ask(anyString(), anyString(), eq(MismatchAnalysisResult.class))).thenReturn(RESULT);

        MismatchAnalysisResponse res = analysisService.analyze(valueDiff.getId(), false, "admin");

        assertThat(res.recommendation()).isEqualTo(AiRecommendation.RESOLVED);
        assertThat(res.analyzedBy()).isEqualTo("admin");
        assertThat(res.aiGenerated()).isTrue();
        assertThat(analysisRepository.findByMismatchId(valueDiff.getId())).isPresent();

        ArgumentCaptor<String> userPrompt = ArgumentCaptor.forClass(String.class);
        verify(aiClient).ask(anyString(), userPrompt.capture(), eq(MismatchAnalysisResult.class));
        assertThat(userPrompt.getValue())
                .startsWith("<mismatch>")
                .contains("type: VALUE_DIFF", "match_key: " + valueDiff.getMatchKey(), valueDiff.getDiffDetail());
    }

    @Test
    @DisplayName("AI 가 무시를 권해도 KEEP_OPEN 과 낮은 확신도로 저장한다 (#111)")
    void ignoredIsNeverRecommended() {
        when(aiClient.ask(anyString(), anyString(), eq(MismatchAnalysisResult.class))).thenReturn(
                new MismatchAnalysisResult("원인", "근거", AiRecommendation.IGNORED, AiConfidence.HIGH));

        MismatchAnalysisResponse res = analysisService.analyze(valueDiff.getId(), false, "admin");

        assertThat(res.recommendation()).isEqualTo(AiRecommendation.KEEP_OPEN);
        assertThat(res.confidence()).isEqualTo(AiConfidence.LOW);
    }

    @Test
    @DisplayName("프롬프트는 무시를 선택지로 주지 않고, 데이터에 없는 값을 쓰지 말라고 한다 (#111)")
    void promptDoesNotOfferIgnore() {
        assertThat(MismatchAnalysisPrompt.SYSTEM)
                .doesNotContain("IGNORED")
                .contains("diff 에 없는 상태 값");
        assertThat(MismatchGroupPrompt.SYSTEM).doesNotContain("IGNORED");
    }

    @Test
    @DisplayName("이미 분석한 불일치는 AI 를 다시 부르지 않고, refresh 일 때만 다시 부른다")
    void cachedUnlessRefresh() {
        when(aiClient.ask(anyString(), anyString(), eq(MismatchAnalysisResult.class))).thenReturn(RESULT);
        analysisService.analyze(valueDiff.getId(), false, "admin");

        analysisService.analyze(valueDiff.getId(), false, "admin");
        verify(aiClient, times(1)).ask(anyString(), anyString(), any());

        MismatchAnalysisResult second = new MismatchAnalysisResult("다른 원인", "근거",
                AiRecommendation.KEEP_OPEN, AiConfidence.LOW);
        when(aiClient.ask(anyString(), anyString(), eq(MismatchAnalysisResult.class))).thenReturn(second);
        MismatchAnalysisResponse refreshed = analysisService.analyze(valueDiff.getId(), true, "admin2");

        verify(aiClient, times(2)).ask(anyString(), anyString(), any());
        assertThat(refreshed.cause()).isEqualTo("다른 원인");
        assertThat(refreshed.analyzedBy()).isEqualTo("admin2");
        assertThat(analysisRepository.count()).isEqualTo(1);   // 덮어쓰기, 행은 하나
    }

    @Test
    @DisplayName("분석은 불일치 상태를 바꾸지 않는다")
    void doesNotChangeStatus() {
        when(aiClient.ask(anyString(), anyString(), eq(MismatchAnalysisResult.class))).thenReturn(RESULT);
        analysisService.analyze(valueDiff.getId(), false, "admin");

        assertThat(mismatchRepository.findById(valueDiff.getId()).orElseThrow().getStatus())
                .isEqualTo(MismatchStatus.OPEN);
    }

    @Test
    @DisplayName("AI 호출이 실패하면 예외를 그대로 알리고 아무것도 저장하지 않는다")
    void aiFailureSavesNothing() {
        when(aiClient.ask(anyString(), anyString(), eq(MismatchAnalysisResult.class)))
                .thenThrow(new AiCallException("AI 가 이 요청에 답하지 않았습니다 (refusal)"));

        assertThatThrownBy(() -> analysisService.analyze(valueDiff.getId(), false, "admin"))
                .isInstanceOf(AiCallException.class);
        assertThat(analysisRepository.count()).isZero();
    }

    @Test
    @DisplayName("AI 가 꺼져 있으면 새 분석은 AiUnavailableException, 저장된 결과 조회는 된다")
    void disabled() {
        when(aiClient.ask(anyString(), anyString(), eq(MismatchAnalysisResult.class))).thenReturn(RESULT);
        analysisService.analyze(valueDiff.getId(), false, "admin");
        when(aiClient.isEnabled()).thenReturn(false);

        assertThatThrownBy(() -> analysisService.analyze(valueDiff.getId(), true, "admin"))
                .isInstanceOf(AiUnavailableException.class);
        assertThat(analysisService.find(valueDiff.getId())).isPresent();
    }

    @Test
    @DisplayName("없는 불일치는 NotFoundException 이고 AI 를 부르지 않는다")
    void notFound() {
        assertThatThrownBy(() -> analysisService.analyze(999_999L, false, "admin"))
                .isInstanceOf(NotFoundException.class);
        verify(aiClient, never()).ask(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("API: USER 는 조회(분석 전 204)만, 분석은 ADMIN. 꺼져 있으면 503, AI 오류는 502")
    void api() throws Exception {
        String url = "/api/mismatches/" + valueDiff.getId() + "/ai-analysis";

        mvc.perform(get(url).with(user("u").roles("USER"))).andExpect(status().isNoContent());
        mvc.perform(post(url).with(user("u").roles("USER"))).andExpect(status().isForbidden());

        when(aiClient.ask(anyString(), anyString(), eq(MismatchAnalysisResult.class)))
                .thenThrow(new AiCallException("AI 호출에 실패했습니다"));
        mvc.perform(post(url).with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AI_ERROR"));

        when(aiClient.isEnabled()).thenReturn(false);
        mvc.perform(post(url).with(user("admin").roles("ADMIN")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AI_DISABLED"));

        when(aiClient.isEnabled()).thenReturn(true);
        when(aiClient.ask(anyString(), anyString(), eq(MismatchAnalysisResult.class))).thenReturn(RESULT);
        mvc.perform(post(url).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendation").value("RESOLVED"))
                .andExpect(jsonPath("$.aiGenerated").value(true));
        mvc.perform(get(url).with(user("u").roles("USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analyzedBy").value("admin"));
    }

    @Test
    @DisplayName("상세 화면: 분석 결과와 AI 추정 표시가 보인다")
    void detailPage() throws Exception {
        when(aiClient.ask(anyString(), anyString(), eq(MismatchAnalysisResult.class))).thenReturn(RESULT);
        analysisService.analyze(valueDiff.getId(), false, "admin");

        String html = mvc.perform(get("/mismatches/" + valueDiff.getId()).with(user("u").roles("USER")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(html).contains("AI 추정", RESULT.cause());
        assertThat(html).doesNotContain("다시 분석");   // 분석 버튼은 ADMIN 에게만 (#98)
        assertThat(mvc.perform(get("/mismatches/" + valueDiff.getId()).with(user("admin").roles("ADMIN")))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .contains("다시 분석");
    }
}
