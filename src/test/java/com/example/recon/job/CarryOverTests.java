package com.example.recon.job;

import com.example.recon.mismatch.MismatchStatusHistory;
import com.example.recon.mismatch.MismatchStatusHistoryRepository;
import com.example.recon.mismatch.MismatchStatusService;
import com.example.recon.support.TestCsv;
import com.example.recon.support.TestDb;
import com.example.recon.upload.UploadService;
import com.example.recon.upload.UploadType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

@SpringBootTest
@ActiveProfiles("test")
class CarryOverTests {

    @Autowired UploadService uploadService;
    @Autowired ReconciliationJobService jobService;
    @Autowired CarryOverService carryOverService;
    @Autowired MismatchStatusService statusService;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean MismatchStatusHistoryRepository historyRepository;

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
    }

    private Long upload(UploadType type, String csv) {
        return uploadService.upload(type, "f.csv", TestCsv.stream(csv), null, true).batchId();
    }

    private JobResponse run(String[] payments, String[] orders) {
        Long a = upload(UploadType.PAYMENT, TestCsv.payments(payments));
        Long b = upload(UploadType.ORDER, TestCsv.orders(orders));
        return jobService.run(new JobRequest(a, b, null, null, null, "2026-11-01", "2026-11-01"));
    }

    private static String pay(String key, int amount) {
        return "imp_" + key + "," + key + "," + amount + ",paid,2026-11-01T10:00:00";
    }

    private static String order(String key, int amount) {
        return key + "," + amount + ",PAID,2026-11-01T10:00:00";
    }

    /** 첫 실행: O-1 누락, O-2 금액 불일치(IGNORED), O-3 누락(IGNORED), O-4 금액 불일치 */
    private JobResponse first() {
        JobResponse job = run(new String[]{pay("O-1", 100), pay("O-2", 100), pay("O-3", 100), pay("O-4", 100)},
                new String[]{order("O-2", 90), order("O-4", 90)});
        statusService.change(id(job, "O-2"), "IGNORED", "확인함", "KNOWN_ISSUE", "kim");
        statusService.change(id(job, "O-3"), "IGNORED", "확인함", "KNOWN_ISSUE", "kim");
        return job;
    }

    /** 재수집: O-1 해결, O-2 그대로, O-3 은 유형이 바뀜, O-4 그대로 */
    private JobResponse second() {
        return run(new String[]{pay("O-1", 100), pay("O-2", 100), pay("O-3", 100), pay("O-4", 100)},
                new String[]{order("O-1", 100), order("O-2", 90), order("O-3", 50), order("O-4", 90)});
    }

    private Long id(JobResponse job, String key) {
        return jdbc.queryForObject("SELECT id FROM mismatch WHERE job_id = ? AND match_key = ?",
                Long.class, job.id(), key);
    }

    private Map<String, Object> row(JobResponse job, String key) {
        return jdbc.queryForMap("SELECT status, resolved_by, reason, first_seen_job_id FROM mismatch WHERE job_id = ? AND match_key = ?",
                job.id(), key);
    }

    @Test
    @DisplayName("해소·이어받기·유형 변경, 두 번 호출해도 같다")
    void resolvesAndInherits() {
        JobResponse first = first();
        JobResponse second = second();

        assertThat(row(first, "O-1")).containsEntry("STATUS", "RESOLVED").containsEntry("RESOLVED_BY", "system:auto");
        assertThat(row(second, "O-2")).containsEntry("STATUS", "IGNORED").containsEntry("RESOLVED_BY", "kim").containsEntry("REASON", "KNOWN_ISSUE")
                .containsEntry("FIRST_SEEN_JOB_ID", first.id());
        assertThat(row(second, "O-3")).containsEntry("STATUS", "OPEN");
        assertThat(row(second, "O-4")).containsEntry("STATUS", "OPEN").containsEntry("FIRST_SEEN_JOB_ID", first.id());

        statusService.change(id(second, "O-2"), "OPEN", "다시 확인", "lee");
        // 이전 Job 은 대체됐으므로 그쪽 불일치는 바꿀 수 없다 (#116)
        assertThatThrownBy(() -> statusService.change(id(first, "O-1"), "OPEN", "다시 확인", "lee"))
                .isInstanceOf(com.example.recon.common.exception.ConflictException.class);
        CarryOverResult again = carryOverService.carryOver(second.id());
        assertThat(again.resolved()).isZero();
        assertThat(again.inherited()).isZero();
        assertThat(row(second, "O-2")).containsEntry("STATUS", "OPEN");
        assertThat(row(first, "O-1")).containsEntry("STATUS", "RESOLVED");
    }

    private Map<String, Object> job(JobResponse job) {
        return jdbc.queryForMap("SELECT status, superseded_by_job_id FROM reconciliation_job WHERE id = ?", job.id());
    }

    @Test
    @DisplayName("같은 전략·기간의 새 Job 이 성공하면 직전 Job 을 대체한다 (#116)")
    void supersedesPreviousOfSameScope() {
        JobResponse first = first();
        JobResponse second = second();

        assertThat(job(first)).containsEntry("STATUS", "SUPERSEDED").containsEntry("SUPERSEDED_BY_JOB_ID", second.id());
        assertThat(job(second)).containsEntry("STATUS", "SUCCESS");
    }

    @Test
    @DisplayName("중간에 실패하면 하나도 바뀌지 않고, Job 은 성공으로 남으며 다시 돌릴 수 있다")
    void failureChangesNothing() {
        JobResponse first = first();
        // 해소 이력은 저장되고 이어받기 이력에서 실패하게 한다
        doThrow(new IllegalStateException("boom")).when(historyRepository).save(
                org.mockito.ArgumentMatchers.argThat((MismatchStatusHistory h) -> h != null && h.getMemo() != null
                        && h.getMemo().contains("이어받음")));

        JobResponse second = second();

        assertThat(second.status()).isEqualTo("SUCCESS");
        assertThat(row(first, "O-1")).containsEntry("STATUS", "OPEN");
        assertThat(row(second, "O-2")).containsEntry("STATUS", "OPEN").containsEntry("FIRST_SEEN_JOB_ID", null);
        assertThat(job(first)).as("이어받지 못하면 대체하지 않는다").containsEntry("STATUS", "SUCCESS");

        org.mockito.Mockito.reset(historyRepository);
        CarryOverResult result = carryOverService.carryOver(second.id());
        assertThat(result.resolved()).isEqualTo(1);
        assertThat(result.inherited()).isEqualTo(1);
    }

    @Test
    @DisplayName("강제 재실행해도 처음 발견한 Job 은 그대로다 (OPEN 과 처리한 건 모두)")
    void forceRerunKeepsFirstSeen() {
        Long a = upload(UploadType.PAYMENT, TestCsv.payments(pay("O-1", 100), pay("O-2", 100)));
        Long b = upload(UploadType.ORDER, TestCsv.orders(order("O-3", 100)));
        JobResponse first = jobService.run(new JobRequest(a, b, null, null, null, "2026-11-01", "2026-11-01"));
        statusService.change(id(first, "O-2"), "IGNORED", "확인함", "KNOWN_ISSUE", "kim");

        JobResponse again = jobService.run(new JobRequest(a, b, null, null, true, "2026-11-01", "2026-11-01"));

        assertThat(again.id()).isNotEqualTo(first.id());
        assertThat(row(again, "O-1")).containsEntry("STATUS", "OPEN").containsEntry("FIRST_SEEN_JOB_ID", first.id());
        assertThat(row(again, "O-2")).containsEntry("STATUS", "IGNORED").containsEntry("FIRST_SEEN_JOB_ID", first.id());
    }

    @Test
    @DisplayName("기간 없는 Job 은 이어 보지 않는다")
    void noPeriodNoCarryOver() {
        Long a = upload(UploadType.PAYMENT, TestCsv.payments(pay("O-1", 100)));
        Long b = upload(UploadType.ORDER, TestCsv.orders(order("O-2", 100)));
        JobResponse job = jobService.run(JobRequest.of(a, b, null));

        assertThat(carryOverService.carryOver(job.id()).previousJobId()).isNull();
        assertThatThrownBy(() -> carryOverService.carryOver(999L)).hasMessageContaining("999");
    }
}
