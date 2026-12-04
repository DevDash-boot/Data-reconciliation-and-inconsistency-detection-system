package com.example.recon.dashboard;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;

/** 대조 Job AI 요약 API. 생성(POST)은 ADMIN, 조회(GET)는 USER. (#68) */
@RestController
@RequestMapping("/api/jobs/{id}/ai-summary")
@RequiredArgsConstructor
public class JobAiSummaryController {

    private final JobAiSummaryService summaryService;

    @GetMapping
    public ResponseEntity<JobAiSummaryResponse> get(@PathVariable Long id) {
        return summaryService.find(id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping
    public JobAiSummaryResponse generate(@PathVariable Long id,
                                         @RequestParam(defaultValue = "false") boolean refresh,
                                         Principal principal) {
        return summaryService.generate(id, refresh, principal == null ? null : principal.getName());
    }
}
