package com.example.recon.mismatch;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 불일치를 규칙으로 묶는 키. 같은 입력이면 항상 같은 키다 (AI 를 쓰지 않는다). (#70)
 * - MISSING_IN_A / MISSING_IN_B: 유형 하나가 한 그룹
 * - DUPLICATE: 어느 쪽에 중복이 있는지 (A, B, AB)
 * - VALUE_DIFF: 다른 필드의 조합 + 금액 방향(결제가 큰지 작은지) + 상태 값 쌍
 */
public record MismatchGroupKey(String key, String label) {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final int MAX_VALUE = 30;

    public static MismatchGroupKey of(MismatchType type, String diffDetail) {
        return switch (type) {
            case MISSING_IN_A -> new MismatchGroupKey("MISSING_IN_A", "주문만 있고 결제 없음");
            case MISSING_IN_B -> new MismatchGroupKey("MISSING_IN_B", "결제만 있고 주문 없음");
            case DUPLICATE -> duplicate(diffDetail);
            case VALUE_DIFF -> valueDiff(diffDetail);
        };
    }

    private static MismatchGroupKey duplicate(String diff) {
        JsonNode node = parse(diff);
        int a = node == null ? 0 : node.path("countA").asInt(0);
        int b = node == null ? 0 : node.path("countB").asInt(0);
        if (a > 1 && b > 1) {
            return new MismatchGroupKey("DUPLICATE:AB", "결제·주문 양쪽 중복");
        }
        if (a > 1) {
            return new MismatchGroupKey("DUPLICATE:A", "결제 쪽 중복");
        }
        if (b > 1) {
            return new MismatchGroupKey("DUPLICATE:B", "주문 쪽 중복");
        }
        return new MismatchGroupKey("DUPLICATE:?", "중복 (건수 정보 없음)");
    }

    private static MismatchGroupKey valueDiff(String diff) {
        JsonNode node = parse(diff);
        if (node == null || !node.isObject() || node.isEmpty()) {
            return new MismatchGroupKey("VALUE_DIFF:?", "값 차이 (상세 정보 없음)");
        }
        List<String> names = new ArrayList<>(node.propertyNames());
        names.sort(null);
        List<String> keys = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        // NET 전략(#78): 원 금액·취소액은 순액 차이의 근거일 뿐이라 그룹을 나누지 않는다
        if (names.contains("netAmount")) {
            names.removeAll(List.of("gross", "cancel"));
        }
        for (String field : names) {
            String a = value(node.path(field).path("a"));
            String b = value(node.path(field).path("b"));
            switch (field) {
                case "amount", "netAmount" -> {
                    String dir = direction(a, b);
                    String name = field.equals("amount") ? "금액" : "순액";
                    keys.add(field + "(" + dir + ")");
                    labels.add(switch (dir) {
                        case "a>b" -> name + " 차이 (결제가 큼)";
                        case "a<b" -> name + " 차이 (주문이 큼)";
                        default -> name + " 차이";
                    });
                }
                case "status" -> {
                    keys.add("status(" + a + "/" + b + ")");
                    labels.add("상태 차이 (결제 " + a + " / 주문 " + b + ")");
                }
                default -> {
                    keys.add(cut(field));
                    labels.add(cut(field) + " 차이");
                }
            }
        }
        return new MismatchGroupKey("VALUE_DIFF:" + String.join("+", keys), String.join(" + ", labels));
    }

    private static String direction(String a, String b) {
        try {
            int c = new BigDecimal(a).compareTo(new BigDecimal(b));
            return c > 0 ? "a>b" : c < 0 ? "a<b" : "?";
        } catch (NumberFormatException e) {
            return "?";
        }
    }

    private static String value(JsonNode n) {
        String v = n.isMissingNode() || n.isNull() ? "" : n.asString();
        return cut(v.isBlank() ? "(빈 값)" : v.strip().toUpperCase(Locale.ROOT));
    }

    private static String cut(String s) {
        return s.length() <= MAX_VALUE ? s : s.substring(0, MAX_VALUE);
    }

    private static JsonNode parse(String diff) {
        if (diff == null || diff.isBlank()) {
            return null;
        }
        try {
            return JSON.readTree(diff);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
