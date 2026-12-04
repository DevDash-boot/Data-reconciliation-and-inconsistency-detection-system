package com.example.recon.upload;

import java.util.List;
import java.util.Map;

/**
 * 컬럼 매핑 제안. 이 값은 제안일 뿐이고, 사용자가 확인한 mapping 을 업로드 요청에 넣어야 적용된다. (#71)
 * standard=true 면 헤더가 이미 표준이라 AI 를 부르지 않았다 (aiUsed=false).
 */
public record CsvMappingSuggestion(UploadType type, List<String> standardHeader, List<String> fileHeader,
                                   boolean standard, boolean aiUsed, Map<String, String> mapping,
                                   List<String> missing, List<String> warnings) {
}
