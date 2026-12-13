package com.example.recon.web;

import com.example.recon.job.JobRequest;
import com.example.recon.job.JobResponse;
import com.example.recon.job.ReconciliationJobService;
import com.example.recon.support.SampleUploads;
import com.example.recon.support.TestDb;
import com.example.recon.upload.UploadService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class WebPageTests {

    @Autowired MockMvc mvc;
    @Autowired UploadService uploadService;
    @Autowired ReconciliationJobService jobService;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
    }

    private JobResponse run() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        return jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), null));
    }

    private void page(String url, String role, String... expected) throws Exception {
        var result = mvc.perform(get(url).with(user("u").roles(role))).andExpect(status().isOk());
        for (String text : expected) {
            result.andExpect(content().string(containsString(text)));
        }
    }

    @Test
    @DisplayName("업로드 화면은 ADMIN 만, Job 이력은 USER 도 본다")
    void permissions() throws Exception {
        run();
        page("/upload", "ADMIN", "대조 실행", "a.csv");
        mvc.perform(get("/upload").with(user("u").roles("USER"))).andExpect(status().isForbidden());
        page("/jobs", "USER", "Job 이력", "SUCCESS");
        mvc.perform(get("/jobs").with(user("u").roles("USER")))
                .andExpect(content().string(not(containsString("href=\"/upload\""))));
    }

    @Test
    @DisplayName("상태 변경 컨트롤은 ADMIN 에게만 보이고, 상세에는 비교 표가 나온다")
    void mismatchPages() throws Exception {
        JobResponse job = run();
        Long id = jdbc.queryForObject("SELECT id FROM mismatch WHERE job_id = ? AND match_key = 'O-3'",
                Long.class, job.id());

        page("/mismatches", "ADMIN", "bulk-action", "row-check");
        page("/mismatches/" + id, "ADMIN", "status-action", "결제 (A)", "처리 이력");
        page("/dashboard", "USER", "처리 필요");
        mvc.perform(get("/mismatches").with(user("u").roles("USER")))
                .andExpect(content().string(not(containsString("bulk-action"))));
        mvc.perform(get("/mismatches/" + id).with(user("u").roles("USER")))
                .andExpect(content().string(not(containsString("status-action"))));
    }

    @Test
    @DisplayName("USER 에게는 그룹 일괄 처리가 보이지 않고, 원천을 정리한 배치는 실행 목록에서 빠진다")
    void hiddenActions() throws Exception {
        JobResponse job = run();
        page("/jobs/" + job.id() + "/groups", "ADMIN", "group-action\" data-key", "bulk-reason");
        page("/mismatches", "ADMIN", "bulk-reason", "TEST_ORDER");
        mvc.perform(get("/jobs/" + job.id() + "/groups").with(user("u").roles("USER")))
                .andExpect(content().string(not(containsString("<button class=\"btn btn-outline-success btn-sm group-action"))))
                .andExpect(content().string(not(containsString("id=\"bulk-reason\""))));

        jdbc.update("UPDATE upload_batch SET purged_at = CURRENT_TIMESTAMP");
        page("/upload", "ADMIN", "원천 정리됨");
        mvc.perform(get("/upload").with(user("u").roles("ADMIN")))
                .andExpect(content().string(not(containsString("a.csv ("))));
    }
}
