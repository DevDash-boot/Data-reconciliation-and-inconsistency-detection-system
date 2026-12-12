package com.example.recon.mismatch;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.LocalDate;
import java.util.function.ToIntFunction;

/** CSV 내보내기 (#81). 조회 권한(USER)이면 쓸 수 있고, 누가 몇 건을 받았는지 로그에 남긴다. */
@Slf4j
@RestController
@RequiredArgsConstructor
public class MismatchExportController {

    private final MismatchExportService exportService;

    /** 목록 API 와 같은 필터 */
    @GetMapping("/api/jobs/{id}/mismatches/export")
    public ResponseEntity<StreamingResponseBody> mismatches(@PathVariable Long id,
                                                            @RequestParam(required = false) String type,
                                                            @RequestParam(required = false) String status,
                                                            @RequestParam(required = false) String keyword,
                                                            @RequestParam(required = false) String from,
                                                            @RequestParam(required = false) String to,
                                                            @RequestParam(required = false) String tentative,
                                                            Principal principal) {
        MismatchSearchCriteria criteria = new MismatchSearchCriteria(id,
                MismatchQueryService.parseEnum(MismatchType.class, type),
                MismatchQueryService.parseEnum(MismatchStatus.class, status),
                keyword,
                MismatchQueryService.parseDate("from", from),
                MismatchQueryService.parseDate("to", to),
                false, MismatchQueryService.parseTentative(tentative));
        MismatchExportService.requireRange(criteria.from(), criteria.to());
        exportService.requireJob(id);
        String user = principal == null ? "anonymous" : principal.getName();
        return csv("mismatches-job-" + id + ".csv", out -> {
            int n = exportService.writeMismatches(criteria, out);
            log.info("[EXPORT] user={} job={} mismatches={}", user, id, n);
            return n;
        });
    }

    @GetMapping("/api/mismatch-history/export")
    public ResponseEntity<StreamingResponseBody> history(@RequestParam(required = false) String from,
                                                         @RequestParam(required = false) String to,
                                                         Principal principal) {
        LocalDate fromDate = MismatchQueryService.parseDate("from", from);
        LocalDate toDate = MismatchQueryService.parseDate("to", to);
        MismatchExportService.requireRange(fromDate, toDate);
        String user = principal == null ? "anonymous" : principal.getName();
        return csv("mismatch-history.csv", out -> {
            int n = exportService.writeHistory(fromDate, toDate, out);
            log.info("[EXPORT] user={} history from={} to={} rows={}", user, fromDate, toDate, n);
            return n;
        });
    }

    private static ResponseEntity<StreamingResponseBody> csv(String fileName, ToIntFunction<Writer> body) {
        StreamingResponseBody stream = out -> body.applyAsInt(new OutputStreamWriter(out, StandardCharsets.UTF_8));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, "text/csv;charset=UTF-8")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .body(stream);
    }
}
