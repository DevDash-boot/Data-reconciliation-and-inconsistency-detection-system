package com.example.recon.mismatch;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 자연어 검색 변환. 조회 기능이라 USER 도 쓸 수 있게 GET 으로 둔다. (#69)
 * 결과는 필터 값일 뿐이고, 실제 검색은 기존 GET /api/mismatches 또는 목록 화면이 한다.
 */
@RestController
@RequiredArgsConstructor
public class NaturalSearchController {

    private final NaturalSearchService searchService;

    /** GET /api/mismatches/ai-search?q=지난주 금액 다른 것 중 아직 처리 안 한 것 */
    @GetMapping("/api/mismatches/ai-search")
    public NaturalSearchResponse interpret(@RequestParam(required = false) String q) {
        return searchService.interpret(q);
    }
}
