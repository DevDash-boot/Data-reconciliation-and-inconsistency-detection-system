package com.example.recon.ingest;

import com.example.recon.common.exception.BadRequestException;
import com.example.recon.upload.UploadResult;
import com.example.recon.upload.UploadType;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

@RestController
@RequestMapping("/api/ingest")
@RequiredArgsConstructor
public class IngestController {

    private static final int MAX_DAYS = 31;

    private final IngestService ingestService;

    /** POST /api/ingest?type=PAYMENT&from=2026-11-01&to=2026-11-01 (ADMIN). 새 배치 201, 같은 내용 200 */
    @PostMapping
    public ResponseEntity<UploadResult> ingest(@RequestParam String type, @RequestParam String from,
                                               @RequestParam String to) {
        UploadType uploadType;
        LocalDate start;
        LocalDate end;
        try {
            uploadType = UploadType.valueOf(type.trim().toUpperCase());
            start = LocalDate.parse(from.trim());
            end = LocalDate.parse(to.trim());
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw new BadRequestException("type 은 PAYMENT/ORDER, from·to 는 yyyy-MM-dd 여야 합니다");
        }
        if (start.isAfter(end) || !end.isBefore(start.plusDays(MAX_DAYS))) {
            throw new BadRequestException("기간은 from <= to 이고 " + MAX_DAYS + "일 이내여야 합니다");
        }
        UploadResult result = ingestService.ingest(uploadType, start, end);
        return ResponseEntity.status(result.reused() ? HttpStatus.OK : HttpStatus.CREATED).body(result);
    }
}
