package com.example.recon.dashboard;

import com.example.recon.common.exception.NotFoundException;
import com.example.recon.job.JobResponse;
import com.example.recon.mismatch.MismatchReason;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 대시보드 화면. 차트 데이터는 JSON 문자열로 만들어 템플릿에 그대로 넣는다.
 * (라벨은 enum 이름과 날짜뿐이라 따옴표 이스케이프가 필요 없다)
 * 주의: JMustache 는 null/없는 값에서 예외가 날 수 있으므로 모든 값을 채워서 넘긴다.
 */
@Controller
@RequiredArgsConstructor
public class DashboardViewController {

    private final DashboardService dashboardService;
    private final JobAiSummaryService summaryService;

    @GetMapping("/dashboard")
    public String dashboard(@RequestParam(required = false) Long jobId, Model model) {
        DashboardSummary s = dashboardService.summary(jobId);

        model.addAttribute("jobId", jobId == null ? "" : jobId);
        model.addAttribute("total", s.total());
        model.addAttribute("tentative", s.tentative());
        model.addAttribute("hasTentative", s.tentative() > 0);
        model.addAttribute("open", s.byStatus().getOrDefault("OPEN", 0L));
        model.addAttribute("openUrl", "/mismatches?status=OPEN" + (jobId == null ? "" : "&jobId=" + jobId));
        model.addAttribute("scopeLabel", jobId == null ? "전체 Job" : "Job #" + jobId);
        model.addAttribute("typeLabelsJson", strings(s.byType().keySet()));
        model.addAttribute("typeValuesJson", numbers(s.byType().values()));
        model.addAttribute("statusLabelsJson", strings(s.byStatus().keySet()));
        model.addAttribute("statusValuesJson", numbers(s.byStatus().values()));
        model.addAttribute("dailyLabelsJson", strings(s.daily().stream().map(DailyCount::date).toList()));
        model.addAttribute("dailyValuesJson", numbers(s.daily().stream().map(DailyCount::count).toList()));

        List<Map<String, Object>> reasons = new ArrayList<>();
        s.ignoredByReason().forEach((code, count) -> {
            if (count > 0) {
                reasons.add(Map.of("code", code, "label", MismatchReason.valueOf(code).label(), "count", count));
            }
        });
        model.addAttribute("reasons", reasons);
        model.addAttribute("hasReasons", !reasons.isEmpty());

        List<Map<String, Object>> jobs = new ArrayList<>();
        for (JobResponse j : s.recentJobs()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", j.id());
            row.put("status", j.status());
            row.put("strategy", j.strategy());
            row.put("period", j.periodFrom() == null ? "전체" : j.periodFrom() + " ~ " + j.periodTo());
            row.put("totalA", j.totalA());
            row.put("totalB", j.totalB());
            row.put("mismatches", j.missingInA() + j.missingInB() + j.duplicate() + j.valueDiff());
            jobs.add(row);
        }
        model.addAttribute("jobs", jobs);
        model.addAttribute("hasJobs", !jobs.isEmpty());

        // AI 요약 (#68): 고른 Job, 없으면 가장 최근 성공 Job
        Long summaryJobId = jobId != null ? jobId : s.recentJobs().stream()
                .filter(j -> "SUCCESS".equals(j.status())).map(JobResponse::id).findFirst().orElse(null);
        model.addAttribute("summaryJobId", summaryJobId == null ? "" : summaryJobId);
        model.addAttribute("aiEnabled", summaryService.isEnabled());
        Optional<JobAiSummaryResponse> summary = summaryJobId == null ? Optional.empty() : findSummary(summaryJobId);
        model.addAttribute("hasSummary", summary.isPresent());
        // AI 가 꺼져 있고 저장된 요약도 없으면 카드를 숨긴다
        model.addAttribute("showSummaryCard", summaryJobId != null && (summaryService.isEnabled() || summary.isPresent()));
        summary.ifPresent(a -> {
            model.addAttribute("summaryHeadline", a.headline());
            model.addAttribute("summaryText", a.summary());
            model.addAttribute("summaryWatchPoints", a.watchPoints());
            model.addAttribute("summaryCompared", a.previousJobId() == null ? "첫 성공 Job" : "Job #" + a.previousJobId() + " 과 비교");
            model.addAttribute("summaryAt", String.valueOf(a.generatedAt()).replace('T', ' ').replaceAll("\\.\\d+$", ""));
        });
        return "dashboard";
    }

    /** 없는 Job 번호를 넣어도 대시보드는 열리게 한다 */
    private Optional<JobAiSummaryResponse> findSummary(Long jobId) {
        try {
            return summaryService.find(jobId);
        } catch (NotFoundException e) {
            return Optional.empty();
        }
    }

    private static String strings(java.util.Collection<String> values) {
        return values.stream().map(v -> "\"" + v + "\"").collect(Collectors.joining(",", "[", "]"));
    }

    private static String numbers(java.util.Collection<Long> values) {
        return values.stream().map(String::valueOf).collect(Collectors.joining(",", "[", "]"));
    }
}
