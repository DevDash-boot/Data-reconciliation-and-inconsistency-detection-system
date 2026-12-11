package com.example.recon.upload;

import com.example.recon.ai.AiClient;
import com.example.recon.ai.AiUnavailableException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * CSV 컬럼 매핑 제안. (#71, ADR-009)
 * - 헤더가 표준과 같으면 AI 를 부르지 않는다.
 * - 다르면 헤더와 앞 SAMPLE_ROWS 행(값은 MAX_CELL 자까지)만 보내 매핑을 제안받고, 서버가 다시 검증한다.
 * - 적재는 하지 않는다. 사용자가 확인한 매핑을 업로드 요청에 넣어야 적용된다.
 */
@Service
@RequiredArgsConstructor
public class CsvMappingService {

    static final int SAMPLE_ROWS = 3;
    static final int MAX_CELL = 40;

    private final AiClient aiClient;

    public CsvMappingSuggestion suggest(UploadType type, InputStream in) {
        List<String> standard = type == UploadType.PAYMENT ? PaymentCsvMapper.HEADER : OrderCsvMapper.HEADER;
        List<String> optional = optional(type);
        List<String> header;
        List<List<String>> rows = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line = br.readLine();
            if (line == null || line.isBlank()) {
                throw new InvalidCsvException("빈 파일입니다. 헤더 행이 필요합니다.");
            }
            if (line.charAt(0) == '\uFEFF') {
                line = line.substring(1);
            }
            header = parse(line).stream().map(String::trim).toList();
            if (CsvTable.isStandard(header, standard, optional)) {
                return new CsvMappingSuggestion(type, standard, header, true, false, identity(header), List.of(), List.of());
            }
            if (!aiClient.isEnabled()) {
                throw new AiUnavailableException();
            }
            while (rows.size() < SAMPLE_ROWS && (line = br.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                try {
                    rows.add(CsvParser.parseLine(line).stream().map(v -> cut(v.trim())).toList());
                } catch (IllegalArgumentException ignored) {
                    // 읽을 수 없는 샘플 행은 보내지 않는다
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        CsvMappingResult result = aiClient.ask(CsvMappingPrompt.SYSTEM,
                CsvMappingPrompt.user(type, standard, header, rows), CsvMappingResult.class);
        return validate(type, standard, header, result);
    }

    /** AI 제안을 검증한다. 헤더에 없는 컬럼, 두 번 쓴 컬럼, 모르는 표준 컬럼은 버리고 경고한다. */
    static CsvMappingSuggestion validate(UploadType type, List<String> standard, List<String> header,
                                         CsvMappingResult result) {
        Map<String, String> mapping = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        Set<String> used = new HashSet<>();
        List<CsvMappingResult.Match> matches = result == null || result.columns() == null ? List.of() : result.columns();
        for (CsvMappingResult.Match m : matches) {
            if (m == null || m.standardColumn() == null) {
                continue;
            }
            String std = m.standardColumn().trim();
            String file = m.fileColumn() == null ? "" : m.fileColumn().trim();
            if (!(standard.contains(std) || optional(type).contains(std))
                    || mapping.containsKey(std) || file.isEmpty()) {
                continue;
            }
            if (!header.contains(file)) {
                warnings.add(std + ": 파일에 없는 컬럼이라 뺐습니다 (" + file + ")");
            } else if (!used.add(file)) {
                warnings.add(std + ": 이미 다른 컬럼에 쓴 " + file + " 라 뺐습니다");
            } else {
                mapping.put(std, file);
            }
        }
        List<String> missing = standard.stream().filter(c -> !mapping.containsKey(c)).toList();
        if (result != null && result.note() != null && !result.note().isBlank()) {
            warnings.add(result.note().strip());
        }
        // 표준 순서로 정렬
        Map<String, String> ordered = new LinkedHashMap<>();
        Stream.concat(standard.stream(), optional(type).stream())
                .filter(mapping::containsKey).forEach(c -> ordered.put(c, mapping.get(c)));
        return new CsvMappingSuggestion(type, standard, header, false, true, ordered, missing, List.copyOf(warnings));
    }

    private static List<String> optional(UploadType type) {
        return type == UploadType.PAYMENT ? PaymentCsvMapper.OPTIONAL : OrderCsvMapper.OPTIONAL;
    }

    private static List<String> parse(String headerLine) {
        try {
            return CsvParser.parseLine(headerLine);
        } catch (IllegalArgumentException e) {
            throw new InvalidCsvException("헤더를 읽을 수 없습니다: " + e.getMessage());
        }
    }

    private static Map<String, String> identity(List<String> standard) {
        Map<String, String> m = new LinkedHashMap<>();
        standard.forEach(c -> m.put(c, c));
        return m;
    }

    private static String cut(String v) {
        return v.length() <= MAX_CELL ? v : v.substring(0, MAX_CELL) + "…";
    }
}
