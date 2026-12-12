package com.example.recon.mismatch;

import com.example.recon.common.exception.BadRequestException;
import com.example.recon.common.exception.NotFoundException;
import com.example.recon.job.ReconciliationJobRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 불일치·처리 이력 CSV 내보내기 (#81). 전체를 메모리에 올리지 않고 JDBC 로 흘려 보낸다.
 * 필터 조건은 목록 검색(MismatchQueryRepositoryImpl)과 같아야 한다.
 */
@Service
@RequiredArgsConstructor
public class MismatchExportService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int FETCH_SIZE = 1000;

    private final JdbcTemplate jdbc;
    private final ReconciliationJobRepository jobRepository;

    /** 응답을 쓰기 시작하기 전에 부른다 (쓰기 시작하면 상태 코드를 바꿀 수 없다) */
    public void requireJob(Long jobId) {
        if (!jobRepository.existsById(jobId)) {
            throw new NotFoundException("Job 을 찾을 수 없습니다: " + jobId);
        }
    }

    public static void requireRange(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BadRequestException("from 은 to 보다 늦을 수 없습니다: " + from + " > " + to);
        }
    }

    /** @return 내보낸 건수 */
    public int writeMismatches(MismatchSearchCriteria c, Writer out) {
        StringBuilder sql = new StringBuilder("SELECT match_key, type, status, reason, memo, resolved_by, "
                + "resolved_at, diff_detail FROM mismatch WHERE job_id = ?");
        List<Object> args = new ArrayList<>(List.of(c.jobId()));
        if (c.type() != null) {
            sql.append(" AND type = ?");
            args.add(c.type().name());
        }
        if (c.status() != null) {
            sql.append(" AND status = ?");
            args.add(c.status().name());
        }
        if (c.keyword() != null && !c.keyword().isBlank()) {
            sql.append(" AND match_key LIKE ? ESCAPE ?");
            args.add(c.keyword().trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
            args.add("\\");
        }
        if (c.tentative() != null) {
            sql.append(" AND tentative = ?");
            args.add(c.tentative());
        }
        appendRange(sql, args, "created_at", c.from(), c.to());
        sql.append(" ORDER BY id DESC");

        return write(out, new String[]{"키", "유형", "상태", "사유", "메모", "처리자", "처리 시각",
                "A 금액", "B 금액", "차이", "상세"}, sql.toString(), args, (rs, csv) -> {
            Diff diff = Diff.of(rs.getString("diff_detail"));
            csv.row(rs.getString("match_key"), rs.getString("type"), rs.getString("status"), rs.getString("reason"),
                    rs.getString("memo"), rs.getString("resolved_by"), time(rs.getTimestamp("resolved_at")),
                    diff.a(), diff.b(), diff.gap(), diff.summary());
        });
    }

    public int writeHistory(LocalDate from, LocalDate to, Writer out) {
        StringBuilder sql = new StringBuilder("SELECT h.id, m.job_id, m.match_key, h.from_status, h.to_status, "
                + "h.reason, h.memo, h.changed_by, h.changed_at FROM mismatch_status_history h "
                + "JOIN mismatch m ON m.id = h.mismatch_id WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        appendRange(sql, args, "h.changed_at", from, to);
        sql.append(" ORDER BY h.id");

        return write(out, new String[]{"이력 ID", "Job", "키", "이전 상태", "변경 상태", "사유", "메모", "처리자",
                "처리 시각"}, sql.toString(), args, (rs, csv) -> csv.row(rs.getLong(1), rs.getLong(2),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                rs.getString(8), time(rs.getTimestamp(9))));
    }

    private static void appendRange(StringBuilder sql, List<Object> args, String column, LocalDate from, LocalDate to) {
        if (from != null) {
            sql.append(" AND ").append(column).append(" >= ?");
            args.add(Timestamp.valueOf(from.atStartOfDay()));
        }
        if (to != null) {
            sql.append(" AND ").append(column).append(" < ?");
            args.add(Timestamp.valueOf(to.plusDays(1).atStartOfDay()));
        }
    }

    @FunctionalInterface
    private interface RowWriter {
        void write(java.sql.ResultSet rs, CsvWriter csv) throws java.sql.SQLException, IOException;
    }

    private int write(Writer out, String[] header, String sql, List<Object> args, RowWriter row) {
        int[] count = {0};
        try {
            CsvWriter csv = new CsvWriter(out);
            csv.row((Object[]) header);
            int fetchSize = fetchSize();
            jdbc.query(con -> {
                PreparedStatement ps = con.prepareStatement(sql);
                ps.setFetchSize(fetchSize);
                for (int i = 0; i < args.size(); i++) {
                    ps.setObject(i + 1, args.get(i));
                }
                return ps;
            }, (RowCallbackHandler) rs -> {
                try {
                    row.write(rs, csv);
                    count[0]++;
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return count[0];
    }

    /** MySQL 드라이버는 Integer.MIN_VALUE 여야 한 행씩 흘려 받는다 */
    private int fetchSize() {
        String product = jdbc.execute((ConnectionCallback<String>) c -> c.getMetaData().getDatabaseProductName());
        return "MySQL".equals(product) ? Integer.MIN_VALUE : FETCH_SIZE;
    }

    private static String time(Timestamp t) {
        return t == null ? "" : t.toLocalDateTime().withNano(0).toString().replace('T', ' ');
    }

    /** diff_detail 에서 뽑은 금액과 요약. 금액 차이가 없으면 금액 칸은 비운다. */
    record Diff(Long a, Long b, Long gap, String summary) {

        static Diff of(String json) {
            if (json == null || json.isBlank()) {
                return new Diff(null, null, null, "");
            }
            JsonNode node;
            try {
                node = JSON.readTree(json);
            } catch (RuntimeException e) {
                return new Diff(null, null, null, json);
            }
            if (node.has("countA")) {
                return new Diff(null, null, null,
                        "결제 " + node.path("countA").asInt(0) + "건 / 주문 " + node.path("countB").asInt(0) + "건");
            }
            if (node.has("presentIn")) {
                return new Diff(null, null, null,
                        "A".equals(node.path("presentIn").asString()) ? "결제에만 있음" : "주문에만 있음");
            }
            Long a = number(node.path("amount").path("a"));
            Long b = number(node.path("amount").path("b"));
            List<String> parts = new ArrayList<>();
            for (String field : node.propertyNames()) {
                parts.add(field + ": " + text(node.path(field).path("a")) + " → " + text(node.path(field).path("b")));
            }
            return new Diff(a, b, a == null || b == null ? null : a - b, String.join("; ", parts));
        }

        private static String text(JsonNode n) {
            return n.isMissingNode() || n.isNull() ? "" : n.asString();
        }

        private static Long number(JsonNode n) {
            try {
                return Long.valueOf(text(n));
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }
}
