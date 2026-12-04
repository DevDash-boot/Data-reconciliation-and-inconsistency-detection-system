package com.example.recon.mismatch;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;

/** 불일치 AI 원인 분석 API. 분석(POST)은 ADMIN, 조회(GET)는 USER. (#67) */
@RestController
@RequestMapping("/api/mismatches/{id}/ai-analysis")
@RequiredArgsConstructor
public class MismatchAnalysisController {

    private final MismatchAnalysisService analysisService;

    /** 저장된 결과. 아직 분석하지 않았으면 204. */
    @GetMapping
    public ResponseEntity<MismatchAnalysisResponse> get(@PathVariable Long id) {
        return analysisService.find(id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** 분석. 결과가 이미 있으면 그대로 주고, refresh=true 면 다시 분석한다. */
    @PostMapping
    public MismatchAnalysisResponse analyze(@PathVariable Long id,
                                            @RequestParam(defaultValue = "false") boolean refresh,
                                            Principal principal) {
        return analysisService.analyze(id, refresh, principal == null ? null : principal.getName());
    }
}
