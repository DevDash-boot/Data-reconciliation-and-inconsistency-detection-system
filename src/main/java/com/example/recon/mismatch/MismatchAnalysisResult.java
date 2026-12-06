package com.example.recon.mismatch;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/** AI 응답 스키마 (structured outputs). 필드 설명이 그대로 JSON 스키마 description 이 된다. (#67) */
public record MismatchAnalysisResult(
        @JsonPropertyDescription("가장 그럴듯한 불일치 원인. 한국어 2문장 이내. 추정이면 추정이라고 쓴다")
        String cause,
        @JsonPropertyDescription("판단 근거. 데이터의 값(금액, 상태, 건수 등)을 그대로 인용한다. 한국어 3문장 이내")
        String evidence,
        @JsonPropertyDescription("권장 최종 처리: RESOLVED(맞춰야 할 차이), IGNORED(처리 불필요한 정상 차이), KEEP_OPEN(판단 어려움)")
        AiRecommendation recommendation,
        @JsonPropertyDescription("이 추정의 확신도")
        AiConfidence confidence) {
}
