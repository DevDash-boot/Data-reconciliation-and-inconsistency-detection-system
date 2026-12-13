package com.example.recon.retention;

import com.example.recon.metrics.ReconMetrics;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 보존 기간이 지난 배치의 원천 행(source_payment / source_order)만 지운다. (#87)
 * 배치 메타·Job·불일치·처리 이력은 남긴다. 그 배치를 쓰는 (대체되지 않은) Job 에 OPEN 불일치가 있거나
 * 실행 중이면 건너뛴다. 긴 락을 피하려고 나눠 지우며, 트랜잭션으로 묶지 않는다.
 */
@Service
@Slf4j
public class SourceRetentionService {

    private static final int CHUNK = 10_000;

    /** 원천 행이 남아 있어야 하는 배치가 아닌 것 */
    private static final String NOT_IN_USE = " AND NOT EXISTS (SELECT 1 FROM reconciliation_job j "
            + "WHERE (j.payment_batch_id = upload_batch.id OR j.order_batch_id = upload_batch.id) "
            + "AND (j.status IN ('PENDING', 'RUNNING') OR (j.status <> 'SUPERSEDED' AND EXISTS "
            + "(SELECT 1 FROM mismatch m WHERE m.job_id = j.id AND m.status = 'OPEN'))))";

    public record Result(int batches, long rows) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ReconMetrics metrics;
    private final int sourceDays;

    public SourceRetentionService(JdbcTemplate jdbc, Clock clock, ReconMetrics metrics,
                                  @Value("${recon.retention.source-days:0}") int sourceDays) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.metrics = metrics;
        this.sourceDays = sourceDays;
    }

    /** 오늘 몫을 이 서버가 맡으면 실행한다. 다른 서버가 이미 맡았거나 꺼져 있으면 비어 있다. */
    public Optional<Result> runDaily() {
        if (sourceDays <= 0) {
            return Optional.empty();
        }
        LocalDate today = LocalDate.now(clock);
        try {
            jdbc.update("INSERT INTO retention_run (run_date) VALUES (?)", Date.valueOf(today));
        } catch (DuplicateKeyException e) {
            return Optional.empty();
        }
        Result result = purge(LocalDateTime.now(clock).minusDays(sourceDays));
        jdbc.update("UPDATE retention_run SET batches = ?, deleted_rows = ? WHERE run_date = ?",
                result.batches(), result.rows(), Date.valueOf(today));
        metrics.purged(result.batches(), result.rows());
        log.info("[RETENTION] 배치 {}개, 원천 {}행 정리", result.batches(), result.rows());
        return Optional.of(result);
    }

    /** cutoff 보다 먼저 만든 배치를 정리한다. 정확히 cutoff 인 배치는 남긴다. */
    Result purge(LocalDateTime cutoff) {
        List<Map<String, Object>> candidates = jdbc.queryForList(
                "SELECT id, type FROM upload_batch WHERE created_at < ? AND purged_at IS NULL" + NOT_IN_USE
                        + " ORDER BY id", Timestamp.valueOf(cutoff));
        int batches = 0;
        long rows = 0;
        for (Map<String, Object> batch : candidates) {
            long id = ((Number) batch.get("id")).longValue();
            // 먼저 표시해 새 Job 을 막는다. 해시를 비워야 같은 파일을 다시 올릴 때 이 배치를 재사용하지 않는다
            int marked = jdbc.update("UPDATE upload_batch SET purged_at = ?, content_hash = NULL "
                    + "WHERE id = ? AND purged_at IS NULL" + NOT_IN_USE, Timestamp.valueOf(LocalDateTime.now(clock)), id);
            if (marked == 0) {
                continue;
            }
            batches++;
        }
        // 표시된 배치의 행을 지운다. 지난번에 중단되어 남은 행도 함께 정리된다
        for (String table : List.of("source_payment", "source_order")) {
            List<Long> ids = jdbc.queryForList("SELECT id FROM upload_batch b WHERE purged_at IS NOT NULL "
                    + "AND EXISTS (SELECT 1 FROM " + table + " s WHERE s.batch_id = b.id)", Long.class);
            for (Long id : ids) {
                int deleted;
                do {
                    deleted = jdbc.update("DELETE FROM " + table + " WHERE batch_id = ? LIMIT " + CHUNK, id);
                    rows += deleted;
                } while (deleted == CHUNK);
            }
        }
        return new Result(batches, rows);
    }
}
