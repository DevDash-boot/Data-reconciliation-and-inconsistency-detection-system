package com.example.recon.job;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 서버가 Job 실행 도중 종료되면 RUNNING 으로 남아 같은 요청이 영원히 409 가 된다.
 * 시작할 때 PENDING/RUNNING 으로 남은 Job 을 FAILED 로 정리해 다시 실행할 수 있게 한다.
 * 재실행(force) 도중이었다면 대체했던 기존 Job 을 SUCCESS 로 되돌린다. (#80)
 * (서버를 여러 대 띄우는 환경에서는 다른 서버의 실행 중 Job 까지 정리하므로 별도 방식이 필요하다)
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class JobRecovery implements ApplicationRunner {

    private final JdbcTemplate jdbc;

    @Override
    public void run(ApplicationArguments args) {
        int n = jdbc.update(
                "UPDATE reconciliation_job SET status = 'FAILED', active_key = NULL, finished_at = ?, "
                        + "error_message = ? WHERE status IN ('PENDING', 'RUNNING')",
                Timestamp.valueOf(LocalDateTime.now()), "서버가 재시작되어 중단된 Job");
        if (n > 0) {
            log.warn("중단된 Job {}건을 FAILED 로 정리했습니다", n);
        }
        restoreSuperseded();
    }

    private void restoreSuperseded() {
        List<Long> ids = jdbc.queryForList(
                "SELECT prev.id FROM reconciliation_job prev JOIN reconciliation_job new_job "
                        + "ON prev.superseded_by_job_id = new_job.id "
                        + "WHERE prev.status = 'SUPERSEDED' AND new_job.status = 'FAILED'", Long.class);
        for (Long id : ids) {
            jdbc.update("UPDATE reconciliation_job SET status = 'SUCCESS', active_key = job_key, "
                    + "superseded_by_job_id = NULL WHERE id = ?", id);
            log.warn("재실행이 끝나지 않아 Job #{} 를 SUCCESS 로 되돌렸습니다", id);
        }
    }
}
