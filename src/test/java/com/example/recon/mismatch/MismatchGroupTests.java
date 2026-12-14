package com.example.recon.mismatch;

import com.example.recon.ai.AiClient;
import com.example.recon.ai.AiUnavailableException;
import com.example.recon.job.JobRequest;
import com.example.recon.job.ReconciliationJob;
import com.example.recon.job.ReconciliationJobRepository;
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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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

/** 원인 패턴 묶기 (#70). AiClient 는 mock. */
@SpringBootTest
@ActiveProfiles("test")
class MismatchGroupTests {

    private static final String AMOUNT_GT = "VALUE_DIFF:amount(a>b)";

    @MockitoBean AiClient aiClient;
    @Autowired MismatchGroupService groupService;
    @Autowired MismatchStatusService statusService;
    @Autowired MismatchRepository mismatchRepository;
    @Autowired MismatchGroupLabelRepository labelRepository;
    @Autowired ReconciliationJobRepository jobRepository;
    @Autowired ReconciliationJobService jobService;
    @Autowired UploadService uploadService;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;

    private Long jobId;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        TestDb.clean(jdbc);
        SampleUploads.Batches b = SampleUploads.upload(uploadService);
        jobId = jobService.run(JobRequest.of(b.paymentBatchId(), b.orderBatchId(), "EXACT")).id();
        // 샘플(유형별 1건, VALUE_DIFF 는 결제가 큼)에 불일치를 더한다: 결제가 큰 금액 차이 6건(합 7건), 상태 차이 2건, 결제 쪽 중복 1건
        ReconciliationJob job = jobRepository.getReferenceById(jobId);
        for (int i = 0; i < 6; i++) {
            add(job, "G-AMT-" + i, MismatchType.VALUE_DIFF, "{\"amount\":{\"a\":\"" + (2000 + i) + "\",\"b\":\"1000\"}}");
        }
        add(job, "G-ST-1", MismatchType.VALUE_DIFF, "{\"status\":{\"a\":\"CANCELLED\",\"b\":\"PAID\"}}");
        add(job, "G-ST-2", MismatchType.VALUE_DIFF, "{\"status\":{\"a\":\"CANCELLED\",\"b\":\"PAID\"}}");
        add(job, "G-DUP-1", MismatchType.DUPLICATE, "{\"countA\":2,\"countB\":1}");
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        when(aiClient.isEnabled()).thenReturn(true);
    }

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
    }

    private void add(ReconciliationJob job, String key, MismatchType type, String diff) {
        mismatchRepository.save(Mismatch.builder().job(job).matchKey(key).type(type).diffDetail(diff).build());
    }

    private long openCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM mismatch WHERE job_id = ? AND status = 'OPEN'", Long.class, jobId);
    }

    @Test
    @DisplayName("모든 OPEN 불일치가 정확히 한 그룹에 들어간다 (건수 합 = 전체, id 겹침 없음)")
    void partitionIsComplete() {
        MismatchGroupsResponse res = groupService.groups(jobId);

        assertThat(res.openTotal()).isEqualTo(openCount()).isEqualTo(SampleUploads.TOTAL_MISMATCHES + 9);
        assertThat(res.groups().stream().mapToInt(MismatchGroupResponse::count).sum()).isEqualTo(res.openTotal());
        assertThat(res.groups().get(0).key()).isEqualTo(AMOUNT_GT);   // 건수 많은 순
        assertThat(res.groups().get(0).sampleIds()).hasSize(MismatchGroupService.SAMPLES_PER_GROUP);

        Set<Long> seen = new HashSet<>();
        for (MismatchGroupResponse g : res.groups()) {
            List<Long> ids = groupService.ids(jobId, g.key()).ids();
            assertThat(ids).hasSize(g.count());
            ids.forEach(id -> assertThat(seen.add(id)).as("id %d 가 두 그룹에 있음", id).isTrue());
        }
        assertThat(seen).hasSize(res.openTotal());
    }

    @Test
    @DisplayName("처리한(OPEN 아닌) 불일치는 그룹에서 빠진다")
    void onlyOpen() {
        List<Long> ids = groupService.ids(jobId, "VALUE_DIFF:status(CANCELLED/PAID)").ids();
        statusService.changeBulk(ids, "IGNORED", "test", "TEST_ORDER", "admin");

        MismatchGroupsResponse res = groupService.groups(jobId);
        assertThat(res.groups()).noneMatch(g -> g.key().equals("VALUE_DIFF:status(CANCELLED/PAID)"));
        assertThat(res.openTotal()).isEqualTo(openCount());
    }

    @Test
    @DisplayName("AI 이름: 요청한 그룹 키만 저장하고, 샘플은 diff 만 보낸다 (매칭 키 없음). 이미 있으면 refresh 때만 다시 부른다")
    void labels() {
        when(aiClient.ask(anyString(), anyString(), eq(GroupLabelResult.class))).thenAnswer(inv -> {
            List<GroupLabelResult.Label> labels = groupService.groups(jobId).groups().stream()
                    .map(g -> new GroupLabelResult.Label(g.key(), "이름-" + g.key(), "설명", AiRecommendation.KEEP_OPEN))
                    .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
            labels.add(new GroupLabelResult.Label("AI 가 만든 그룹", "x", "x", AiRecommendation.IGNORED));
            labels.add(new GroupLabelResult.Label(AMOUNT_GT, "중복 답", "x", AiRecommendation.IGNORED));
            return new GroupLabelResult(labels);
        });

        MismatchGroupsResponse res = groupService.label(jobId, false);

        assertThat(res.groups()).allMatch(g -> g.aiName().equals("이름-" + g.key()));
        assertThat(labelRepository.findByJobId(jobId)).hasSize(res.groups().size());

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(aiClient).ask(anyString(), prompt.capture(), eq(GroupLabelResult.class));
        assertThat(prompt.getValue()).startsWith("<groups>").contains("group_key: " + AMOUNT_GT, "count: 7")
                .doesNotContain("G-AMT-");

        groupService.label(jobId, false);
        verify(aiClient, times(1)).ask(anyString(), anyString(), any());
        groupService.label(jobId, true);
        verify(aiClient, times(2)).ask(anyString(), anyString(), any());
        assertThat(labelRepository.findByJobId(jobId)).hasSize(res.groups().size());
    }

    @Test
    @DisplayName("AI 가 그룹 무시를 권해도 KEEP_OPEN 으로 저장한다 (#111)")
    void ignoredLabelBecomesKeepOpen() {
        when(aiClient.ask(anyString(), anyString(), eq(GroupLabelResult.class))).thenAnswer(inv ->
                new GroupLabelResult(groupService.groups(jobId).groups().stream()
                        .map(g -> new GroupLabelResult.Label(g.key(), "이름", "설명", AiRecommendation.IGNORED))
                        .toList()));

        MismatchGroupsResponse res = groupService.label(jobId, false);

        assertThat(res.groups()).isNotEmpty()
                .allMatch(g -> g.aiRecommendation() == AiRecommendation.KEEP_OPEN);
    }

    @Test
    @DisplayName("AI 가 꺼져 있어도 규칙 그룹은 보이고, 이름 붙이기만 503")
    void disabled() {
        when(aiClient.isEnabled()).thenReturn(false);
        assertThat(groupService.groups(jobId).groups()).isNotEmpty();
        assertThatThrownBy(() -> groupService.label(jobId, false)).isInstanceOf(AiUnavailableException.class);
    }

    @Test
    @DisplayName("1000건이 넘는 그룹은 1000건씩 나눠서 처리한다")
    void bulkLimit() {
        jdbc.batchUpdate("INSERT INTO mismatch (job_id, match_key, type, status, diff_detail, created_at) "
                        + "VALUES (?, ?, 'MISSING_IN_B', 'OPEN', '{\"presentIn\":\"A\"}', CURRENT_TIMESTAMP)",
                java.util.stream.IntStream.range(0, 1000)
                        .mapToObj(i -> new Object[]{jobId, "BULK-" + i}).toList());

        MismatchGroupIdsResponse first = groupService.ids(jobId, "MISSING_IN_B");
        assertThat(first.total()).isEqualTo(1001);
        assertThat(first.truncated()).isTrue();
        assertThat(first.ids()).hasSize(MismatchStatusService.MAX_BULK);

        statusService.changeBulk(first.ids(), "IGNORED", "그룹 일괄 처리", "KNOWN_ISSUE", "admin");
        MismatchGroupIdsResponse rest = groupService.ids(jobId, "MISSING_IN_B");
        assertThat(rest.total()).isEqualTo(1);
        assertThat(rest.truncated()).isFalse();
    }

    @Test
    @DisplayName("API 권한과 그룹 화면")
    void apiAndPage() throws Exception {
        String base = "/api/jobs/" + jobId + "/mismatch-groups";
        mvc.perform(get(base).with(user("u").roles("USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groups[0].key").value(AMOUNT_GT));
        mvc.perform(post(base + "/ai-labels").with(user("u").roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(get(base + "/ids").param("key", "없는 그룹").with(user("u").roles("USER")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/jobs/999999/mismatch-groups").with(user("u").roles("USER")))
                .andExpect(status().isNotFound());

        String html = mvc.perform(get("/jobs/" + jobId + "/groups").with(user("u").roles("USER")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("금액 차이 (결제가 큼)", "상태 차이 (결제 CANCELLED / 주문 PAID)");
        assertThat(html).doesNotContain("AI 로 그룹 이름 붙이기");   // 버튼은 ADMIN 에게만 (#98)
        assertThat(mvc.perform(get("/jobs/" + jobId + "/groups").with(user("admin").roles("ADMIN")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("AI 로 그룹 이름 붙이기");
    }
}
