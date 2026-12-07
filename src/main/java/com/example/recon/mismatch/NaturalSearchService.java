package com.example.recon.mismatch;

import com.example.recon.ai.AiClient;
import com.example.recon.ai.AiUnavailableException;
import com.example.recon.common.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 자연어 검색: 문장을 기존 필터(MismatchSearchCriteria 의 값)로 바꾼다. (#69, ADR-009)
 * SQL 은 만들지 않는다. AI 가 준 값은 서버가 다시 검증하고, 잘못된 값은 버리고 경고로 알린다.
 */
@Service
@RequiredArgsConstructor
public class NaturalSearchService {

    static final int MAX_QUERY = 200;
    static final int MAX_KEYWORD = 100;

    private final AiClient aiClient;
    private final Clock clock;

    public boolean isEnabled() {
        return aiClient.isEnabled();
    }

    public NaturalSearchResponse interpret(String query) {
        String q = query == null ? "" : query.strip();
        if (q.isEmpty()) {
            throw new BadRequestException("검색 문장을 입력하세요");
        }
        if (q.length() > MAX_QUERY) {
            throw new BadRequestException("검색 문장은 " + MAX_QUERY + "자 이하여야 합니다");
        }
        if (!aiClient.isEnabled()) {
            throw new AiUnavailableException();
        }
        LocalDate today = LocalDate.now(clock);
        SearchIntent intent = aiClient.ask(NaturalSearchPrompt.SYSTEM, NaturalSearchPrompt.user(q, today),
                SearchIntent.class);
        return validate(q, intent);
    }

    /** AI 가 준 값을 검증한다. 통과한 값만 남기고, 버린 조건은 경고에 적는다. */
    static NaturalSearchResponse validate(String query, SearchIntent intent) {
        List<String> warnings = new ArrayList<>();

        String jobId = blankToEmpty(intent.jobId());
        if (!jobId.isEmpty() && !jobId.matches("[1-9][0-9]{0,17}")) {
            warnings.add("Job 번호를 알아보지 못해 뺐습니다: " + jobId);
            jobId = "";
        }
        String type = enumName(MismatchType.class, intent.type(), "유형", warnings);
        String status = enumName(MismatchStatus.class, intent.status(), "상태", warnings);

        String keyword = blankToEmpty(intent.keyword());
        if (keyword.length() > MAX_KEYWORD) {
            keyword = keyword.substring(0, MAX_KEYWORD);
            warnings.add("키워드가 너무 길어 " + MAX_KEYWORD + "자까지만 썼습니다");
        }

        LocalDate from = date(intent.from(), "시작일", warnings);
        LocalDate to = date(intent.to(), "종료일", warnings);
        if (from != null && to != null && from.isAfter(to)) {
            warnings.add("기간이 뒤집혀 있어(" + from + " > " + to + ") 기간 조건을 뺐습니다");
            from = null;
            to = null;
        }

        String unsupported = blankToEmpty(intent.unsupported());
        if (!unsupported.isEmpty()) {
            warnings.add("필터로 바꾸지 못한 부분: " + unsupported);
        }

        String fromText = from == null ? "" : from.toString();
        String toText = to == null ? "" : to.toString();
        return new NaturalSearchResponse(query, jobId, type, status, keyword, fromText, toText,
                List.copyOf(warnings), url(jobId, type, status, keyword, fromText, toText));
    }

    private static <E extends Enum<E>> String enumName(Class<E> type, String value, String label, List<String> warnings) {
        String v = blankToEmpty(value).toUpperCase(Locale.ROOT);
        if (v.isEmpty()) {
            return "";
        }
        try {
            return Enum.valueOf(type, v).name();
        } catch (IllegalArgumentException e) {
            warnings.add(label + " 값이 올바르지 않아 뺐습니다: " + value);
            return "";
        }
    }

    private static LocalDate date(String value, String label, List<String> warnings) {
        String v = blankToEmpty(value);
        if (v.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(v);
        } catch (DateTimeParseException e) {
            warnings.add(label + " 형식이 올바르지 않아 뺐습니다: " + value);
            return null;
        }
    }

    private static String url(String jobId, String type, String status, String keyword, String from, String to) {
        StringBuilder sb = new StringBuilder("/mismatches?size=20");
        param(sb, "jobId", jobId);
        param(sb, "type", type);
        param(sb, "status", status);
        param(sb, "keyword", keyword);
        param(sb, "from", from);
        param(sb, "to", to);
        return sb.toString();
    }

    private static void param(StringBuilder sb, String name, String value) {
        if (!value.isEmpty()) {
            sb.append('&').append(name).append('=').append(URLEncoder.encode(value, StandardCharsets.UTF_8));
        }
    }

    private static String blankToEmpty(String s) {
        return s == null ? "" : s.strip();
    }
}
