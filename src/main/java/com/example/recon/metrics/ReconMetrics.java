package com.example.recon.metrics;

import com.example.recon.job.JobFailedEvent;
import com.example.recon.job.JobSucceededEvent;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** 운영 지표 (#82). 태그에는 매칭 키·사용자 같은 값을 넣지 않는다. */
@Slf4j
@Component
public class ReconMetrics {

    private final MeterRegistry registry;
    private final JdbcTemplate jdbc;

    public ReconMetrics(MeterRegistry registry, JdbcTemplate jdbc) {
        this.registry = registry;
        this.jdbc = jdbc;
        Gauge.builder("recon.mismatch.open", this, ReconMetrics::openCount)
                .description("처리 안 한 불일치 수")
                .register(registry);
    }

    public void ingested(String type, int validRows, int errorRows) {
        registry.counter("recon.ingest.rows", "type", type, "result", "valid").increment(validRows);
        registry.counter("recon.ingest.rows", "type", type, "result", "error").increment(errorRows);
    }

    public void purged(int batches, long rows) {
        registry.counter("recon.retention.batches").increment(batches);
        registry.counter("recon.retention.rows").increment(rows);
    }

    @EventListener
    public void onJobSucceeded(JobSucceededEvent event) {
        record(event.jobId());
    }

    @EventListener
    public void onJobFailed(JobFailedEvent event) {
        record(event.jobId());
    }

    private void record(long jobId) {
        try {
            jdbc.query("SELECT status, started_at, finished_at FROM reconciliation_job WHERE id = ?",
                    (RowCallbackHandler) rs -> {
                        if (rs.getTimestamp(2) != null && rs.getTimestamp(3) != null) {
                            registry.timer("recon.job.duration", "status", rs.getString(1))
                                    .record(Duration.between(rs.getTimestamp(2).toInstant(),
                                            rs.getTimestamp(3).toInstant()));
                        }
                    }, jobId);
            jdbc.query("SELECT type, COUNT(*) FROM mismatch WHERE job_id = ? GROUP BY type",
                    (RowCallbackHandler) rs -> registry.counter("recon.job.mismatches", "type", rs.getString(1))
                            .increment(rs.getLong(2)), jobId);
        } catch (RuntimeException e) {
            log.warn("Job #{} 지표 기록 실패: {}", jobId, e.getMessage());
        }
    }

    private double openCount() {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM mismatch WHERE status = 'OPEN' AND tentative = FALSE "
                + "AND job_id NOT IN (SELECT id FROM reconciliation_job WHERE status = 'SUPERSEDED')", Long.class);
        return n == null ? 0 : n;
    }
}
