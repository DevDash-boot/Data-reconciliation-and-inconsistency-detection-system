package com.example.recon.upload;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 표준 컬럼 → 파일 컬럼 매핑 검증. (#71)
 * 사람이 확인한 매핑으로만 업로드한다. 매핑은 헤더 이름과 순서만 바꾸고, 값 검증은 기존 행 검증을 그대로 거친다.
 */
public final class ColumnMapping {

    private ColumnMapping() {
    }

    /** 매핑의 문제 목록. 비어 있으면 쓸 수 있는 매핑이다. */
    public static List<String> problems(List<String> standard, List<String> fileHeader, Map<String, String> mapping) {
        return problems(standard, List.of(), fileHeader, mapping);
    }

    /** optional 컬럼은 매핑하지 않아도 된다 (#78) */
    public static List<String> problems(List<String> standard, List<String> optional, List<String> fileHeader,
                                        Map<String, String> mapping) {
        List<String> problems = new ArrayList<>();
        for (String key : mapping.keySet()) {
            if (!standard.contains(key) && !optional.contains(key)) {
                problems.add("알 수 없는 표준 컬럼입니다: " + key);
            }
        }
        List<String> missing = standard.stream()
                .filter(c -> mapping.get(c) == null || mapping.get(c).isBlank()).toList();
        if (!missing.isEmpty()) {
            problems.add("매핑에 빠진 필수 컬럼: " + missing);
        }
        Set<String> used = new HashSet<>();
        List<String> all = new ArrayList<>(standard);
        all.addAll(optional);
        for (String col : all) {
            String fileCol = mapping.get(col);
            if (fileCol == null || fileCol.isBlank()) {
                continue;
            }
            int count = (int) fileHeader.stream().filter(fileCol::equals).count();
            if (count == 0) {
                problems.add("파일에 없는 컬럼입니다: " + fileCol);
            } else if (count > 1) {
                problems.add("파일에 같은 이름의 컬럼이 여러 개라 구분할 수 없습니다: " + fileCol);
            }
            if (!used.add(fileCol)) {
                problems.add("파일 컬럼 " + fileCol + " 을 두 번 썼습니다");
            }
        }
        return problems;
    }

    /** 표준 컬럼 순서대로 파일 컬럼의 위치. 문제가 있으면 파일 전체를 거부한다. */
    static int[] resolve(List<String> standard, List<String> fileHeader, Map<String, String> mapping) {
        return resolve(standard, List.of(), fileHeader, mapping);
    }

    /** 매핑하지 않은 선택 컬럼의 위치는 -1 */
    static int[] resolve(List<String> standard, List<String> optional, List<String> fileHeader,
                         Map<String, String> mapping) {
        List<String> problems = problems(standard, optional, fileHeader, mapping);
        if (!problems.isEmpty()) {
            throw new InvalidCsvException("컬럼 매핑이 올바르지 않습니다: " + String.join(" / ", problems));
        }
        List<String> all = new ArrayList<>(standard);
        all.addAll(optional);
        int[] idx = new int[all.size()];
        for (int i = 0; i < all.size(); i++) {
            String fileCol = mapping.get(all.get(i));
            idx[i] = fileCol == null || fileCol.isBlank() ? -1 : fileHeader.indexOf(fileCol);
        }
        return idx;
    }
}
