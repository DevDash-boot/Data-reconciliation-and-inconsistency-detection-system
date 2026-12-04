package com.example.recon.mismatch;

import java.util.List;

/**
 * 자연어 검색 변환 결과. 화면은 이 값으로 필터 폼을 채우고, 사용자가 확인한 뒤 검색한다. (#69)
 * 각 값은 검증을 통과한 것만 들어 있고(없으면 빈 문자열), 버린 조건은 warnings 에 남긴다.
 */
public record NaturalSearchResponse(String query, String jobId, String type, String status, String keyword,
                                    String from, String to, List<String> warnings, String searchUrl) {
}
