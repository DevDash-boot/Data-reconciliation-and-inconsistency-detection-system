package com.example.recon.mismatch;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * 자연어 검색 → 필터 변환 결과 (AI 응답 스키마, #69).
 * 모든 값은 문자열이고, 조건이 없으면 빈 문자열이다. 서버가 다시 검증한다.
 */
public record SearchIntent(
        @JsonPropertyDescription("Job 번호(숫자). 언급이 없으면 빈 문자열")
        String jobId,
        @JsonPropertyDescription("MISSING_IN_A, MISSING_IN_B, DUPLICATE, VALUE_DIFF 중 하나. 없으면 빈 문자열")
        String type,
        @JsonPropertyDescription("OPEN, RESOLVED, IGNORED 중 하나. 없으면 빈 문자열")
        String status,
        @JsonPropertyDescription("매칭 키(주문번호)의 앞부분. 없으면 빈 문자열")
        String keyword,
        @JsonPropertyDescription("발견일 시작 yyyy-MM-dd. 없으면 빈 문자열")
        String from,
        @JsonPropertyDescription("발견일 끝 yyyy-MM-dd (그날 포함). 없으면 빈 문자열")
        String to,
        @JsonPropertyDescription("필터로 표현하지 못한 요청이 있으면 한국어 한 문장으로. 없으면 빈 문자열")
        String unsupported) {
}
