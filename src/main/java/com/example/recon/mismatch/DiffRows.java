package com.example.recon.mismatch;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** diff_detail JSON 을 화면의 "항목 / 결제(A) / 주문(B)" 표로 바꾼다. (#98) 읽을 수 없으면 빈 목록. */
final class DiffRows {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private DiffRows() {
    }

    static List<Map<String, Object>> of(String detail) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (detail == null || detail.isBlank()) {
            return rows;
        }
        JsonNode root;
        try {
            root = JSON.readTree(detail);
        } catch (RuntimeException e) {
            return rows;
        }
        if (root.has("presentIn")) {
            boolean inA = "A".equals(root.path("presentIn").asString(""));
            rows.add(row("존재 여부", inA ? "있음" : "없음", inA ? "없음" : "있음"));
        } else if (root.has("countA")) {
            rows.add(row("행 수", root.path("countA").asString(""), root.path("countB").asString("")));
        } else {
            for (Map.Entry<String, JsonNode> e : root.properties()) {
                rows.add(row(e.getKey(), e.getValue().path("a").asString(""), e.getValue().path("b").asString("")));
            }
        }
        return rows;
    }

    private static Map<String, Object> row(String field, String a, String b) {
        return Map.of("field", field, "a", a, "b", b);
    }
}
