package com.example.recon.dashboard;

import java.time.LocalDateTime;
import java.util.List;

/** Job AI 요약 응답. 숫자는 이 응답이 아니라 Job/대시보드 API 의 서버 값을 쓴다. (#68) */
public record JobAiSummaryResponse(Long jobId, Long previousJobId, String headline, String summary,
                                   List<String> watchPoints, String generatedBy, LocalDateTime generatedAt,
                                   boolean aiGenerated) {

    public static JobAiSummaryResponse from(JobAiSummary s) {
        return new JobAiSummaryResponse(s.getJobId(), s.getPreviousJobId(), s.getHeadline(), s.getSummary(),
                s.watchPointList(), s.getGeneratedBy(), s.getGeneratedAt(), true);
    }
}
