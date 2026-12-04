package com.example.recon.mismatch;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;

/** AI 응답 스키마: 그룹마다 이름과 설명. (#70) */
public record GroupLabelResult(
        @JsonPropertyDescription("입력의 그룹마다 하나씩")
        List<Label> groups) {

    public record Label(
            @JsonPropertyDescription("입력에 있던 group_key 를 그대로")
            String groupKey,
            @JsonPropertyDescription("원인을 나타내는 짧은 이름. 한국어 20자 이내")
            String name,
            @JsonPropertyDescription("추정 원인과 확인할 점. 한국어 2문장 이내. 추정이면 추정이라고 쓴다")
            String description,
            @JsonPropertyDescription("권장 최종 처리: RESOLVED, IGNORED, KEEP_OPEN")
            AiRecommendation recommendation) {
    }
}
