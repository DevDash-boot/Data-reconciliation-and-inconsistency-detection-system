package com.example.recon.mismatch;

import com.example.recon.common.PageResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 불일치 목록/상세 화면. 템플릿에서 다루기 쉽도록 Map 으로 값을 넘긴다.
 * 주의: JMustache 는 값이 null 이거나 없으면 예외가 날 수 있으므로 null 대신 빈 문자열을 넘긴다.
 */
@Controller
@RequiredArgsConstructor
public class MismatchViewController {

    private final MismatchQueryService queryService;
    private final MismatchAnalysisService analysisService;
    private final NaturalSearchService naturalSearchService;
    private final MismatchGroupService groupService;
    private final MismatchStatusService statusService;

    @GetMapping("/mismatches")
    public String list(@RequestParam(required = false) Long jobId,
                       @RequestParam(required = false) String type,
                       @RequestParam(required = false) String status,
                       @RequestParam(required = false) String keyword,
                       @RequestParam(required = false) String from,
                       @RequestParam(required = false) String to,
                       @RequestParam(required = false) String tentative,
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(defaultValue = "20") int size,
                       Model model) {
        MismatchType typeFilter = MismatchQueryService.parseEnum(MismatchType.class, type);
        MismatchStatus statusFilter = MismatchQueryService.parseEnum(MismatchStatus.class, status);
        LocalDate fromDate = MismatchQueryService.parseDate("from", from);
        LocalDate toDate = MismatchQueryService.parseDate("to", to);
        PageResult<MismatchResponse> result = queryService.search(
                new MismatchSearchCriteria(jobId, typeFilter, statusFilter, keyword, fromDate, toDate, false,
                        MismatchQueryService.parseTentative(tentative)), page, size);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (MismatchResponse m : result.content()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", m.id());
            row.put("jobId", m.jobId());
            row.put("matchKey", m.matchKey());
            row.put("type", m.type().name());
            row.put("status", m.status().name());
            row.put("createdAt", toSeconds(m.createdAt()));
            row.put("tentative", m.tentative());
            rows.add(row);
        }

        String base = "/mismatches?size=" + size
                + (jobId != null ? "&jobId=" + jobId : "")
                + (typeFilter != null ? "&type=" + typeFilter.name() : "")
                + (statusFilter != null ? "&status=" + statusFilter.name() : "")
                + (keyword != null && !keyword.isBlank() ? "&keyword=" + URLEncoder.encode(keyword, StandardCharsets.UTF_8) : "")
                + (fromDate != null ? "&from=" + fromDate : "")
                + (toDate != null ? "&to=" + toDate : "")
                + (tentative != null && !tentative.isBlank()
                        ? "&tentative=" + URLEncoder.encode(tentative, StandardCharsets.UTF_8) : "");

        Boolean tentativeFilter = MismatchQueryService.parseTentative(tentative);
        model.addAttribute("tentativeOnly", Boolean.TRUE.equals(tentativeFilter));
        model.addAttribute("tentativeAll", tentativeFilter == null);
        model.addAttribute("reasonOptions", reasonOptions());
        model.addAttribute("sizeOptions", List.of(20, 50, 100).stream()
                .map(n -> Map.<String, Object>of("value", n, "selected", n == result.size())).toList());
        String quick = "/mismatches" + (jobId != null ? "?jobId=" + jobId + "&" : "?");
        model.addAttribute("openUrl", quick + "status=OPEN");
        model.addAttribute("allUrl", jobId != null ? "/mismatches?jobId=" + jobId : "/mismatches");
        model.addAttribute("openActive", statusFilter == MismatchStatus.OPEN);
        model.addAttribute("allActive", statusFilter == null);
        model.addAttribute("rows", rows);
        model.addAttribute("hasRows", !rows.isEmpty());
        model.addAttribute("jobId", jobId == null ? "" : jobId);   // Mustache 는 null 값을 싫어하므로 빈 문자열
        model.addAttribute("keyword", keyword == null ? "" : keyword);
        model.addAttribute("from", fromDate == null ? "" : fromDate.toString());
        model.addAttribute("to", toDate == null ? "" : toDate.toString());
        // 내보내기(#81)는 Job 단위라 Job 을 고른 경우에만 링크를 보인다
        model.addAttribute("exportUrl", jobId == null ? ""
                : "/api/jobs/" + jobId + "/mismatches/export" + base.substring("/mismatches".length()));
        model.addAttribute("canExport", jobId != null);
        model.addAttribute("typeOptions", options(MismatchType.values(), typeFilter));
        model.addAttribute("statusOptions", options(MismatchStatus.values(), statusFilter));
        model.addAttribute("totalElements", result.totalElements());
        model.addAttribute("pageDisplay", result.page() + 1);
        model.addAttribute("totalPages", Math.max(result.totalPages(), 1));
        model.addAttribute("hasPrev", result.page() > 0);
        model.addAttribute("hasNext", result.page() + 1 < result.totalPages());
        model.addAttribute("prevUrl", base + "&page=" + (result.page() - 1));
        model.addAttribute("nextUrl", base + "&page=" + (result.page() + 1));
        model.addAttribute("aiSearchEnabled", naturalSearchService.isEnabled());   // #69
        return "mismatches";
    }

    @GetMapping("/mismatches/{id}")
    public String detail(@PathVariable Long id, Model model) {
        MismatchResponse m = queryService.get(id);
        model.addAttribute("id", m.id());
        model.addAttribute("jobId", m.jobId());
        model.addAttribute("matchKey", m.matchKey());
        model.addAttribute("type", m.type().name());
        model.addAttribute("status", m.status().name());
        model.addAttribute("diffDetail", m.diffDetail() == null ? "" : m.diffDetail());
        model.addAttribute("resolvedBy", m.resolvedBy() == null ? "" : m.resolvedBy());
        model.addAttribute("memo", m.memo() == null ? "" : m.memo());
        model.addAttribute("createdAt", toSeconds(m.createdAt()));
        model.addAttribute("reason", m.reason() == null ? "" : m.reason().label());

        // 비교 표, 가능한 상태 변경, 처리 이력 (#98)
        List<Map<String, Object>> diffs = DiffRows.of(m.diffDetail());
        model.addAttribute("diffs", diffs);
        model.addAttribute("hasDiffs", !diffs.isEmpty());
        model.addAttribute("reasonOptions", reasonOptions());
        model.addAttribute("canResolve", m.status().canTransitionTo(MismatchStatus.RESOLVED));
        model.addAttribute("canIgnore", m.status().canTransitionTo(MismatchStatus.IGNORED));
        model.addAttribute("canReopen", m.status().canTransitionTo(MismatchStatus.OPEN));
        List<Map<String, Object>> history = new ArrayList<>();
        for (StatusHistoryResponse h : statusService.history(id)) {
            history.add(Map.of(
                    "at", String.valueOf(h.changedAt()).replace('T', ' ').replaceAll("\\.\\d+$", ""),
                    "change", h.fromStatus() + " → " + h.toStatus(),
                    "by", h.changedBy(),
                    "reason", h.reason() == null ? "" : h.reason().label(),
                    "memo", h.memo() == null ? "" : h.memo()));
        }
        model.addAttribute("history", history);
        model.addAttribute("hasHistory", !history.isEmpty());

        // AI 원인 분석 (#67): 저장된 결과가 있으면 보여 주고, 켜져 있으면 분석 버튼을 보인다
        model.addAttribute("aiEnabled", analysisService.isEnabled());
        Optional<MismatchAnalysisResponse> analysis = analysisService.find(id);
        model.addAttribute("hasAnalysis", analysis.isPresent());
        analysis.ifPresent(a -> {
            model.addAttribute("analysisCause", a.cause());
            model.addAttribute("analysisEvidence", a.evidence() == null ? "" : a.evidence());
            model.addAttribute("analysisRecommendation", a.recommendation().name());
            model.addAttribute("analysisConfidence", a.confidence().name());
            model.addAttribute("analysisBy", a.analyzedBy());
            model.addAttribute("analysisAt", String.valueOf(a.analyzedAt()).replace('T', ' ').replaceAll("\\.\\d+$", ""));
        });
        return "mismatch-detail";
    }

    /** 원인 패턴 그룹 화면 (#70). 그룹은 규칙으로 계산하고, AI 이름은 저장된 것이 있으면 보여 준다 */
    @GetMapping("/jobs/{id}/groups")
    public String groups(@PathVariable Long id, Model model) {
        MismatchGroupsResponse res = groupService.groups(id);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (MismatchGroupResponse g : res.groups()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", g.key());
            row.put("ruleLabel", g.ruleLabel());
            row.put("type", g.type().name());
            row.put("count", g.count());
            row.put("overLimit", g.count() > MismatchStatusService.MAX_BULK);
            row.put("samples", g.sampleIds());
            row.put("hasAi", !g.aiName().isEmpty());
            row.put("aiName", g.aiName());
            row.put("aiDescription", g.aiDescription());
            row.put("aiRecommendation", g.aiRecommendation() == null ? "" : g.aiRecommendation().name());
            rows.add(row);
        }
        model.addAttribute("jobId", id);
        model.addAttribute("openTotal", res.openTotal());
        model.addAttribute("rows", rows);
        model.addAttribute("hasRows", !rows.isEmpty());
        model.addAttribute("aiEnabled", groupService.isEnabled());
        model.addAttribute("maxBulk", MismatchStatusService.MAX_BULK);
        return "mismatch-groups";
    }

    private static List<Map<String, Object>> reasonOptions() {
        return Arrays.stream(MismatchReason.values())
                .map(r -> Map.<String, Object>of("value", r.name(), "label", r.label())).toList();
    }

    private static List<Map<String, Object>> options(Enum<?>[] values, Enum<?> selected) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Enum<?> v : values) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("value", v.name());
            o.put("selected", v == selected);
            list.add(o);
        }
        return list;
    }

    /** 화면 표시용: 소수점 이하는 보여 주지 않는다 */
    private static String toSeconds(Object time) {
        return String.valueOf(time).replace('T', ' ').replaceAll("\\.\\d+$", "");
    }
}
