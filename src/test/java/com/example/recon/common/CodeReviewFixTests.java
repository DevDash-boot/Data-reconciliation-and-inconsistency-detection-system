package com.example.recon.common;

import com.example.recon.job.JobRequest;
import com.example.recon.job.ReconciliationJobService;
import com.example.recon.perf.PerfRunner;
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
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 코드 리뷰에서 찾은 결함 (#116) */
@SpringBootTest
@ActiveProfiles("test")
class CodeReviewFixTests {

    @Autowired WebApplicationContext context;
    @Autowired UploadService uploadService;
    @Autowired ReconciliationJobService jobService;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwordEncoder;

    private MockMvc mvc;
    private long mismatchId;

    @BeforeEach
    void setUp() {
        TestDb.clean(jdbc);
        jdbc.update("DELETE FROM app_user WHERE username = 'csrf-admin'");
        jdbc.update("INSERT INTO app_user (username, password, role, created_at) VALUES (?, ?, 'ADMIN', CURRENT_TIMESTAMP)",
                "csrf-admin", passwordEncoder.encode("test-password-1"));
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        Long jobId = jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT")).id();
        mismatchId = jdbc.queryForObject("SELECT MIN(id) FROM mismatch WHERE job_id = ?", Long.class, jobId);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
        jdbc.update("DELETE FROM app_user WHERE username = 'csrf-admin'");
    }

    private String page(String url) throws Exception {
        return mvc.perform(get(url).with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("R-04: 세션 로그인으로 부르는 API 는 CSRF 토큰이 있어야 하고, HTTP Basic 은 없어도 된다")
    void sessionApiNeedsCsrfToken() throws Exception {
        MockHttpSession session = (MockHttpSession) mvc
                .perform(formLogin().user("csrf-admin").password("test-password-1"))
                .andReturn().getRequest().getSession(false);
        String url = "/api/mismatches/" + mismatchId + "/status";
        String body = "{\"status\":\"RESOLVED\",\"memo\":\"확인\"}";

        mvc.perform(patch(url).session(session).contentType("application/json").content(body))
                .andExpect(status().isForbidden());

        String html = mvc.perform(get("/mismatches").session(session)).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        Matcher token = Pattern.compile("const csrfToken = '([^']+)'").matcher(html);
        assertThat(token.find()).as("화면이 CSRF 토큰을 요청에 붙인다").isTrue();
        mvc.perform(patch(url).session(session).header("X-CSRF-TOKEN", token.group(1))
                        .contentType("application/json").content(body))
                .andExpect(status().isOk());

        mvc.perform(patch(url).with(httpBasic("csrf-admin", "test-password-1")).contentType("application/json")
                        .content("{\"status\":\"OPEN\",\"memo\":\"다시\"}"))
                .andExpect(status().isOk());

        // 브라우저가 기억해 둔 Basic 인증이 다른 사이트의 요청에 붙는 경우 (브라우저는 Origin 을 보낸다)
        mvc.perform(patch(url).with(httpBasic("csrf-admin", "test-password-1")).header("Origin", "https://other.example")
                        .contentType("application/json").content(body))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("R-06: 업로드 이력은 최신 것부터 limit 만큼만 준다")
    void uploadListIsLimited() throws Exception {
        mvc.perform(get("/api/uploads").param("limit", "1").with(user("u").roles("USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/uploads").with(user("u").roles("USER")))
                .andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get("/api/uploads").param("limit", "0").with(user("u").roles("USER")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("R-02: 보류 건이 있으면 대시보드에 경고로 보이고, 없으면 안 보인다")
    void dashboardWarnsTentative() throws Exception {
        assertThat(page("/dashboard")).doesNotContain("보류 1건이 집계에서 빠져 있습니다");
        jdbc.update("UPDATE mismatch SET tentative = TRUE WHERE id = ?", mismatchId);
        assertThat(page("/dashboard")).contains("보류 1건이 집계에서 빠져 있습니다");
    }

    @Test
    @DisplayName("R-09: 목록의 발견 시각에 소수점 이하가 없다")
    void listHidesMicroseconds() throws Exception {
        jdbc.update("UPDATE mismatch SET created_at = TIMESTAMP '2026-11-01 10:20:30.123456'");
        assertThat(page("/mismatches")).contains("2026-11-01 10:20:30").doesNotContain("10:20:30.1");
    }

    @Test
    @DisplayName("R-10: AI 꺼짐 안내는 지금 설정 이름을 가리킨다")
    void aiOffMessage() throws Exception {
        assertThat(page("/mismatches/" + mismatchId)).contains("AI_PROVIDER").doesNotContain("ANTHROPIC_API_KEY");
    }

    @Test
    @DisplayName("R-08: 성능 측정은 지울 DB 이름을 확인받아야 한다")
    void perfNeedsConfirm() {
        assertThatThrownBy(() -> PerfRunner.requireConfirm(null, "recon")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> PerfRunner.requireConfirm("recon_perf", "recon"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("--perf.confirm=recon");
        assertThatCode(() -> PerfRunner.requireConfirm("recon", "recon")).doesNotThrowAnyException();
    }
}
