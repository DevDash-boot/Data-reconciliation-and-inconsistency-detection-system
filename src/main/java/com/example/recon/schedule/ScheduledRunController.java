package com.example.recon.schedule;

import com.example.recon.common.exception.BadRequestException;
import com.example.recon.mismatch.MismatchQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/scheduled-runs")
@RequiredArgsConstructor
public class ScheduledRunController {

    private final ScheduledRunStore store;

    /** GET /api/scheduled-runs?from=2026-11-01&to=2026-11-30 (비우면 최근 30일) */
    @GetMapping
    public List<ScheduledRun> list(@RequestParam(required = false) String from,
                                   @RequestParam(required = false) String to) {
        LocalDate end = MismatchQueryService.parseDate("to", to);
        LocalDate start = MismatchQueryService.parseDate("from", from);
        if (end == null) {
            end = LocalDate.now();
        }
        if (start == null) {
            start = end.minusDays(30);
        }
        if (start.isAfter(end)) {
            throw new BadRequestException("from 이 to 보다 늦습니다");
        }
        return store.between(start, end);
    }
}
