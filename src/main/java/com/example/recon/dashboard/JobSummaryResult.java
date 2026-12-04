package com.example.recon.dashboard;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;

/** AI 응답 스키마 (structured outputs). (#68) */
public record JobSummaryResult(
        @JsonPropertyDescription("결과를 한 문장으로. 한국어")
        String headline,
        @JsonPropertyDescription("무엇이 달라졌고 어떤 의미인지 3~5문장. 숫자는 주어진 값만 인용한다. 한국어")
        String summary,
        @JsonPropertyDescription("운영자가 먼저 확인할 것 0~3개, 각각 한 문장. 한국어")
        List<String> watchPoints) {
}
