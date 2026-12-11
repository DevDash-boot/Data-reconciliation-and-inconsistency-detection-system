package com.example.recon.mismatch;

import com.example.recon.common.exception.BadRequestException;
import com.example.recon.dashboard.DashboardService;
import com.example.recon.job.JobRequest;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 처리 사유와 CSV 내보내기 (#81) */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MismatchReasonExportTests {

    @Autowired UploadService uploadService;
    @Autowired ReconciliationJobService jobService;
    @Autowired MismatchStatusService statusService;
    @Autowired MismatchExportService exportService;
    @Autowired DashboardService dashboardService;
    @Autowired MismatchRepository mismatchRepository;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    Long jobId;
    List<Long> ids;

    @BeforeEach
    void setUp() {
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        jobId = jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT")).id();
        ids = mismatchRepository.findByJobId(jobId).stream().map(Mismatch::getId).sorted().toList();
    }

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
    }

    @Test
    @DisplayName("IGNORED 는 사유가 필수이고 OTHER 는 메모도 필수다. 일괄은 하나라도 어기면 전체 미변경")
    void reasonRules() {
        assertThatThrownBy(() -> statusService.change(ids.get(0), "IGNORED", "m", null, "a"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> statusService.change(ids.get(0), "IGNORED", " ", "OTHER", "a"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> statusService.changeBulk(ids, "IGNORED", null, "OTHER", "a"))
                .isInstanceOf(BadRequestException.class);
        assertThat(mismatchRepository.findByJobId(jobId)).extracting(Mismatch::getStatus)
                .containsOnly(MismatchStatus.OPEN);

        statusService.changeBulk(ids, "IGNORED", null, "TEST_ORDER", "a");
        assertThat(dashboardService.summary(null).ignoredByReason()).containsEntry("TEST_ORDER", 3L);
        statusService.change(ids.get(0), "OPEN", null, "a");
        assertThat(mismatchRepository.findById(ids.get(0)).orElseThrow().getReason()).isNull();
        assertThat(statusService.history(ids.get(0))).extracting(StatusHistoryResponse::reason)
                .containsExactly(MismatchReason.TEST_ORDER, null);
    }

    @Test
    @DisplayName("내보내기 건수는 필터 결과와 같고, BOM 을 붙이며 수식 문자를 막는다")
    void export() {
        statusService.change(ids.get(0), "IGNORED", "=HYPERLINK(\"x\")", "OTHER", "a");

        StringWriter all = new StringWriter();
        assertThat(exportService.writeMismatches(criteria(null, null), all)).isEqualTo(3);
        assertThat(all.toString()).startsWith("\uFEFF키,유형").contains("\"'=HYPERLINK(\"\"x\"\")\"")
                .contains("100,90,10");

        StringWriter filtered = new StringWriter();
        assertThat(exportService.writeMismatches(criteria(MismatchStatus.IGNORED, null), filtered)).isEqualTo(1);
        assertThat(exportService.writeMismatches(criteria(null, "O-5"), new StringWriter())).isEqualTo(1);
        assertThat(exportService.writeMismatches(criteria(null, "O_"), new StringWriter())).isZero();
        assertThat(exportService.writeHistory(null, null, new StringWriter())).isEqualTo(1);
    }

    @Test
    @DisplayName("HTTP: USER 도 받을 수 있고, 없는 Job 은 404")
    void http() throws Exception {
        MvcResult started = mvc.perform(get("/api/jobs/{id}/mismatches/export", jobId)
                        .with(user("u").roles("USER")))
                .andExpect(request().asyncStarted()).andReturn();
        byte[] body = mvc.perform(asyncDispatch(started)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(body, StandardCharsets.UTF_8).lines().count()).isEqualTo(4);

        mvc.perform(get("/api/jobs/999999/mismatches/export").with(user("u").roles("USER")))
                .andExpect(status().isNotFound());
    }

    private MismatchSearchCriteria criteria(MismatchStatus status, String keyword) {
        return new MismatchSearchCriteria(jobId, null, status, keyword);
    }
}
