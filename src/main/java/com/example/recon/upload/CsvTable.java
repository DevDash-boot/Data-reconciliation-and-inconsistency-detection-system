package com.example.recon.upload;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * 헤더가 있는 CSV 를 읽어 행 단위로 변환한다.
 * - 헤더가 다르면 파일 전체를 거부한다 (InvalidCsvException)
 * - 컬럼 매핑(표준 → 파일 컬럼)을 받으면 헤더 일치 대신 매핑을 검증하고 컬럼을 표준 순서로 골라 쓴다 (#71)
 * - 개별 행의 오류는 건너뛰고 RowError 로 모은다
 * - UTF-8 BOM(엑셀 저장 파일) 을 처리한다
 */
public final class CsvTable {

    @FunctionalInterface
    public interface RowMapper<T> {
        /** cols 는 trim 된 값. 잘못된 값이면 IllegalArgumentException/DateTimeException 을 던진다. */
        T map(int rowNo, List<String> cols);
    }

    private CsvTable() {
    }

    public static <T> ParseResult<T> parse(Reader reader, List<String> expectedHeader, RowMapper<T> mapper) {
        return parse(reader, expectedHeader, null, mapper);
    }

    /** mapping 이 null 이면 헤더가 표준과 정확히 같아야 한다 (기존 동작). */
    public static <T> ParseResult<T> parse(Reader reader, List<String> expectedHeader, Map<String, String> mapping,
                                           RowMapper<T> mapper) {
        return parse(reader, expectedHeader, List.of(), mapping, mapper);
    }

    /**
     * optional 컬럼은 없어도 된다 (#78). 표준 헤더라면 필수 컬럼 뒤에 붙인다.
     * mapper 에는 항상 expectedHeader + optional 순서로 넘기고, 파일에 없는 선택 컬럼은 빈 문자열이다.
     */
    public static <T> ParseResult<T> parse(Reader reader, List<String> expectedHeader, List<String> optional,
                                           Map<String, String> mapping, RowMapper<T> mapper) {
        BufferedReader br = (reader instanceof BufferedReader b) ? b : new BufferedReader(reader, 1 << 16);
        try {
            String line = br.readLine();
            if (line == null) {
                throw new InvalidCsvException("빈 파일입니다. 헤더 행이 필요합니다.");
            }
            if (!line.isEmpty() && line.charAt(0) == '\uFEFF') {
                line = line.substring(1);
            }
            List<String> header;
            try {
                header = CsvParser.parseLine(line).stream().map(String::trim).toList();
            } catch (IllegalArgumentException e) {
                throw new InvalidCsvException("헤더를 읽을 수 없습니다: " + e.getMessage());
            }
            int[] idx;
            if (mapping == null) {
                if (!isStandard(header, expectedHeader, optional)) {
                    throw new InvalidCsvException("헤더가 올바르지 않습니다. 기대: " + expectedHeader
                            + (optional.isEmpty() ? "" : " (선택: " + optional + ")") + " / 실제: " + header);
                }
                idx = IntStream.range(0, expectedHeader.size() + optional.size())
                        .map(i -> i < header.size() ? i : -1).toArray();
            } else {
                idx = ColumnMapping.resolve(expectedHeader, optional, header, mapping);
            }

            List<T> valid = new ArrayList<>();
            List<RowError> errors = new ArrayList<>();
            int total = 0;
            int lineNo = 1;
            while ((line = br.readLine()) != null) {
                lineNo++;
                if (line.isBlank()) {
                    continue;
                }
                total++;
                try {
                    List<String> cols = CsvParser.parseLine(line);
                    if (cols.size() != header.size()) {
                        throw new IllegalArgumentException(
                                "컬럼 수가 다릅니다. 기대 " + header.size() + "개, 실제 " + cols.size() + "개");
                    }
                    List<String> picked = new ArrayList<>(idx.length);
                    for (int i : idx) {
                        picked.add(i < 0 ? "" : cols.get(i).trim());
                    }
                    valid.add(mapper.map(lineNo, picked));
                } catch (IllegalArgumentException | DateTimeException e) {
                    errors.add(new RowError(lineNo, e.getMessage()));
                }
            }
            return new ParseResult<>(total, valid, errors);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 필수 컬럼 그대로이거나, 그 뒤에 선택 컬럼을 앞에서부터 붙인 헤더 */
    static boolean isStandard(List<String> header, List<String> required, List<String> optional) {
        List<String> all = new ArrayList<>(required);
        all.addAll(optional);
        return header.size() >= required.size() && header.size() <= all.size()
                && header.equals(all.subList(0, header.size()));
    }

    // ---- 값 변환 도우미 ----

    /** 비어 있으면 0. 원 금액(max)보다 클 수 없다. */
    public static long parseDeduction(String value, String field, long max) {
        if (value == null || value.isBlank()) {
            return 0;
        }
        long n = parseAmount(value, field);
        if (n > max) {
            throw new IllegalArgumentException(field + " 는 원 금액(" + max + ")보다 클 수 없습니다: " + value);
        }
        return n;
    }

    public static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 값이 비어 있습니다");
        }
        return value;
    }

    /** 비어 있지 않고 DB 컬럼 길이(글자 수) 이하여야 한다. 넘으면 그 행만 오류다 — INSERT 까지 가면 파일 전체가 실패한다. */
    public static String required(String value, String field, int maxLength) {
        required(value, field);
        int length = value.codePointCount(0, value.length());
        if (length > maxLength) {
            throw new IllegalArgumentException(field + " 는 " + maxLength + "자를 넘을 수 없습니다: " + length + "자");
        }
        return value;
    }

    public static long parseAmount(String value, String field) {
        required(value, field);
        long n;
        try {
            n = Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(field + " 형식이 올바르지 않습니다: " + value);
        }
        if (n < 0) {
            throw new IllegalArgumentException(field + " 는 0 이상이어야 합니다: " + value);
        }
        return n;
    }

    /** "2026-11-01T10:00:00" 또는 "2026-11-01 10:00:00" */
    public static LocalDateTime parseDateTime(String value, String field) {
        required(value, field);
        try {
            return LocalDateTime.parse(value.replace(' ', 'T'), DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException(field + " 형식이 올바르지 않습니다: " + value);
        }
    }
}
