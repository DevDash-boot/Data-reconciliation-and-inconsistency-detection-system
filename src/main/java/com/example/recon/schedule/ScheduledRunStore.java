package com.example.recon.schedule;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Component
public class ScheduledRunStore {

    private static final String SELECT =
            "SELECT run_date, status, job_id, attempts, last_error, updated_at FROM scheduled_run ";

    private static final RowMapper<ScheduledRun> MAPPER = (rs, i) -> new ScheduledRun(
            rs.getDate(1).toLocalDate(), rs.getString(2), rs.getObject(3) == null ? null : rs.getLong(3),
            rs.getInt(4), rs.getString(5), rs.getTimestamp(6).toLocalDateTime());

    private final JdbcTemplate jdbc;

    public ScheduledRunStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ScheduledRun> find(LocalDate date) {
        return jdbc.query(SELECT + "WHERE run_date = ?", MAPPER, Date.valueOf(date)).stream().findFirst();
    }

    public List<ScheduledRun> between(LocalDate from, LocalDate to) {
        return jdbc.query(SELECT + "WHERE run_date BETWEEN ? AND ? ORDER BY run_date", MAPPER,
                Date.valueOf(from), Date.valueOf(to));
    }

    /**
     * 이 날짜의 실행권을 얻는다. 처음이면 행을 만들고(UNIQUE), 이미 있으면 읽은 상태·시도 횟수가
     * 그대로일 때만 가져온다. 다른 서버가 먼저 가져갔으면 false.
     *
     * @param rerunSuccess 성공한 날짜도 다시 돌릴지 (보류 재확인)
     * @param staleBefore  이보다 오래 RUNNING 인 행은 중단된 것으로 본다
     */
    public boolean claim(LocalDate date, boolean rerunSuccess, LocalDateTime now, LocalDateTime staleBefore) {
        Optional<ScheduledRun> current = find(date);
        if (current.isEmpty()) {
            try {
                jdbc.update("INSERT INTO scheduled_run (run_date, status, attempts, updated_at) VALUES (?, 'RUNNING', 1, ?)",
                        Date.valueOf(date), Timestamp.valueOf(now));
                return true;
            } catch (DuplicateKeyException e) {
                return false;
            }
        }
        ScheduledRun run = current.get();
        if (run.status().equals("SUCCESS") && !rerunSuccess) {
            return false;
        }
        if (run.status().equals("RUNNING") && run.updatedAt().isAfter(staleBefore)) {
            return false;
        }
        return jdbc.update("UPDATE scheduled_run SET status = 'RUNNING', attempts = attempts + 1, updated_at = ? "
                        + "WHERE run_date = ? AND status = ? AND attempts = ?",
                Timestamp.valueOf(now), Date.valueOf(date), run.status(), run.attempts()) == 1;
    }

    public void succeed(LocalDate date, long jobId, LocalDateTime now) {
        jdbc.update("UPDATE scheduled_run SET status = 'SUCCESS', job_id = ?, last_error = NULL, updated_at = ? WHERE run_date = ?",
                jobId, Timestamp.valueOf(now), Date.valueOf(date));
    }

    public void fail(LocalDate date, String error, LocalDateTime now) {
        String message = error == null ? "알 수 없는 오류" : error.substring(0, Math.min(error.length(), 1000));
        jdbc.update("UPDATE scheduled_run SET status = 'FAILED', last_error = ?, updated_at = ? WHERE run_date = ?",
                message, Timestamp.valueOf(now), Date.valueOf(date));
    }
}
