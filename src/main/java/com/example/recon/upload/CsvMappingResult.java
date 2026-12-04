package com.example.recon.upload;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;

/** AI 응답 스키마: 표준 컬럼마다 대응하는 파일 컬럼. (#71) */
public record CsvMappingResult(
        @JsonPropertyDescription("표준 컬럼마다 하나씩")
        List<Match> columns,
        @JsonPropertyDescription("값 형식이 표준과 달라 보이는 점 등 사람이 확인할 점. 한국어 한두 문장. 없으면 빈 문자열")
        String note) {

    public record Match(
            @JsonPropertyDescription("표준 컬럼 이름 그대로")
            String standardColumn,
            @JsonPropertyDescription("대응하는 파일 컬럼 이름을 헤더에 적힌 그대로. 대응하는 것이 없으면 빈 문자열")
            String fileColumn) {
    }
}
