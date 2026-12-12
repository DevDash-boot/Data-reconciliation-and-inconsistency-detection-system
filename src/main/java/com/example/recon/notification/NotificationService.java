package com.example.recon.notification;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 알림 규칙 판정과 전송 (#82).
 * - 메시지에는 건수·금액·Job 링크만 넣는다. 매칭 키나 오류 메시지(데이터가 섞일 수 있다)는 넣지 않는다
 * - notification_log 에 (rule, job_id) 를 먼저 넣고 보낸다. 이미 있으면 보내지 않는다
 * - 전송 실패는 FAILED 로 기록만 하고 다시 보내지 않는다
 */
@Slf4j
@Service
public class NotificationService {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcTemplate jdbc;
    private final Notifier notifier;
    private final long spikeCount;
    private final long spikeIncreasePercent;
    private final long spikeIncreaseMinCount;
    private final long amountGap;
    private final String baseUrl;

    public NotificationService(JdbcTemplate jdbc, Notifier notifier,
                               @Value("${recon.notify.spike.count:100}") long spikeCount,
                               @Value("${recon.notify.spike.increase-percent:50}") long spikeIncreasePercent,
                               @Value("${recon.notify.spike.increase-min-count:10}") long spikeIncreaseMinCount,
                               @Value("${recon.notify.amount-gap:100000}") long amountGap,
                               @Value("${recon.notify.base-url:http://localhost:8080}") String baseUrl) {
        this.jdbc = jdbc;
        this.notifier = notifier;
        this.spikeCount = spikeCount;
        this.spikeIncreasePercent = spikeIncreasePercent;
        this.spikeIncreaseMinCount = spikeIncreaseMinCount;
        this.amountGap = amountGap;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
    }

    public void jobFailed(long jobId) {
        notifyOnce(NotificationRule.JOB_FAILED, jobId, "Job #" + jobId + " 실행 실패. " + baseUrl + "/api/jobs/" + jobId);
    }

    public void jobSucceeded(long jobId) {
        checkSpike(jobId);
        checkAmountGap(jobId);
    }

    /** OPEN 건수가 임계치 이상이거나, 같은 전략의 직전 성공(대체 포함) Job 보다 지정 비율 이상 늘었을 때 */
    private void checkSpike(long jobId) {
        long open = count("SELECT COUNT(*) FROM mismatch WHERE job_id = ? AND status = 'OPEN' AND tentative = FALSE", jobId);
        List<Long> previous = jdbc.queryForList(
                "SELECT p.missing_in_a_count + p.missing_in_b_count + p.duplicate_count + p.value_diff_count "
                        + "- (SELECT COUNT(*) FROM mismatch t WHERE t.job_id = p.id AND t.tentative = TRUE) "
                        + "FROM reconciliation_job p JOIN reconciliation_job c ON c.id = ? "
                        + "WHERE p.id < c.id AND p.strategy = c.strategy AND p.status IN ('SUCCESS', 'SUPERSEDED') "
                        + "ORDER BY p.id DESC LIMIT 1", Long.class, jobId);
        Long before = previous.isEmpty() ? null : previous.get(0);

        boolean tooMany = open >= spikeCount;
        boolean increased = before != null && before > 0 && open >= spikeIncreaseMinCount
                && (open - before) * 100 >= before * spikeIncreasePercent;
        if (tooMany || increased) {
            notifyOnce(NotificationRule.MISMATCH_SPIKE, jobId, "Job #" + jobId + " 불일치 급증: OPEN " + open + "건"
                    + (before == null ? "" : " (직전 " + before + "건)") + ". " + link(jobId));
        }
    }

    /** VALUE_DIFF 의 금액 차이 절댓값 합계 */
    private void checkAmountGap(long jobId) {
        BigDecimal[] sum = {BigDecimal.ZERO};
        long[] rows = {0};
        jdbc.query("SELECT diff_detail FROM mismatch WHERE job_id = ? AND type = 'VALUE_DIFF'",
                (RowCallbackHandler) rs -> {
                    BigDecimal gap = gap(rs.getString(1));
                    if (gap.signum() > 0) {
                        sum[0] = sum[0].add(gap);
                        rows[0]++;
                    }
                }, jobId);
        if (sum[0].compareTo(BigDecimal.valueOf(amountGap)) >= 0 && rows[0] > 0) {
            notifyOnce(NotificationRule.AMOUNT_GAP, jobId, "Job #" + jobId + " 금액 차이 합계 "
                    + sum[0].toPlainString() + " (" + rows[0] + "건). " + link(jobId));
        }
    }

    private static BigDecimal gap(String json) {
        try {
            JsonNode amount = JSON.readTree(json).path("amount");
            return new BigDecimal(amount.path("a").asString()).subtract(new BigDecimal(amount.path("b").asString()))
                    .abs();
        } catch (RuntimeException e) {
            return BigDecimal.ZERO;   // 금액이 같고 다른 필드만 다른 경우
        }
    }

    private void notifyOnce(NotificationRule rule, long jobId, String message) {
        try {
            jdbc.update("INSERT INTO notification_log (rule, job_id, channel, status, message, created_at) "
                            + "VALUES (?, ?, ?, 'PENDING', ?, ?)",
                    rule.name(), jobId, notifier.channel(), message, Timestamp.valueOf(LocalDateTime.now()));
        } catch (DuplicateKeyException e) {
            return;
        }
        String result = "SENT";
        try {
            notifier.send(message);
        } catch (RuntimeException e) {
            result = "FAILED";
            // 예외 메시지에는 webhook URL 이 들어갈 수 있어 종류만 남긴다
            log.warn("알림 전송 실패 rule={} job={}: {}", rule, jobId, e.getClass().getSimpleName());
        }
        jdbc.update("UPDATE notification_log SET status = ? WHERE rule = ? AND job_id = ?", result, rule.name(), jobId);
    }

    private long count(String sql, long jobId) {
        Long n = jdbc.queryForObject(sql, Long.class, jobId);
        return n == null ? 0 : n;
    }

    private String link(long jobId) {
        return baseUrl + "/mismatches?jobId=" + jobId;
    }
}
