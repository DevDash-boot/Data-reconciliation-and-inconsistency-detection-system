package com.example.recon.dashboard;

import com.example.recon.job.JobResponse;

import java.util.List;
import java.util.Map;

/**
 * 대시보드 통계. jobId 가 null 이면 전체 Job 기준.
 * 집계(total, byType, byStatus, daily, ignoredByReason)는 확정 건만이고, 보류 건수는 tentative 에 따로 담는다 (#83).
 * ignoredByReason 은 IGNORED 의 사유별 건수 (#81)
 * byType, byStatus 는 값이 0 이어도 모든 항목을 포함한다. (차트가 비어 보이지 않게)
 */
public record DashboardSummary(Long jobId, long total, Map<String, Long> byType, Map<String, Long> byStatus,
                               List<DailyCount> daily, List<JobResponse> recentJobs,
                               Map<String, Long> ignoredByReason, long tentative) {
}
