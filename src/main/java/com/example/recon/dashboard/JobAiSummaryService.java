package com.example.recon.dashboard;

import com.example.recon.ai.AiClient;
import com.example.recon.ai.AiUnavailableException;
import com.example.recon.common.exception.BadRequestException;
import com.example.recon.job.JobResponse;
import com.example.recon.job.JobStatus;
import com.example.recon.job.ReconciliationJobRepository;
import com.example.recon.job.ReconciliationJobService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * 대조 Job AI 요약. (#68, ADR-009)
 * 숫자(건수, 증감)는 서버가 계산해서 넘기고 AI 는 설명만 한다. AI 호출은 트랜잭션 밖에서 한다.
 */
@Service
@RequiredArgsConstructor
public class JobAiSummaryService {

    private final AiClient aiClient;
    private final ReconciliationJobService jobService;
    private final ReconciliationJobRepository jobRepository;
    private final DashboardService dashboardService;
    private final JobAiSummaryRepository summaryRepository;

    public boolean isEnabled() {
        return aiClient.isEnabled();
    }

    /** 저장된 요약. Job 이 없으면 NotFoundException, 요약 전이면 empty. */
    public Optional<JobAiSummaryResponse> find(Long jobId) {
        jobService.get(jobId);
        return summaryRepository.findByJobId(jobId).map(JobAiSummaryResponse::from);
    }

    public JobAiSummaryResponse generate(Long jobId, boolean refresh, String actor) {
        JobResponse job = jobService.get(jobId);
        if (!JobStatus.SUCCESS.name().equals(job.status())) {
            throw new BadRequestException("성공한 Job 만 요약할 수 있습니다 (Job #" + jobId + ": " + job.status() + ")");
        }
        Optional<JobAiSummary> saved = summaryRepository.findByJobId(jobId);
        if (saved.isPresent() && !refresh) {
            return JobAiSummaryResponse.from(saved.get());
        }
        if (!aiClient.isEnabled()) {
            throw new AiUnavailableException();
        }

        JobResponse previous = jobRepository.findFirstByStatusAndIdLessThanOrderByIdDesc(JobStatus.SUCCESS, jobId)
                .map(j -> jobService.get(j.getId()))
                .orElse(null);
        DashboardSummary current = dashboardService.summary(jobId);
        DashboardSummary all = dashboardService.summary(null);

        JobSummaryResult result = aiClient.ask(JobSummaryPrompt.SYSTEM,
                JobSummaryPrompt.user(job, previous, current.byStatus(), all.daily()), JobSummaryResult.class);

        Long previousId = previous == null ? null : previous.id();
        String by = actor == null || actor.isBlank() ? "system" : actor;
        return JobAiSummaryResponse.from(save(jobId, previousId, result, by));
    }

    private JobAiSummary save(Long jobId, Long previousId, JobSummaryResult result, String by) {
        JobAiSummary entity = summaryRepository.findByJobId(jobId)
                .map(existing -> {
                    existing.apply(previousId, result, by);
                    return existing;
                })
                .orElseGet(() -> new JobAiSummary(jobId, previousId, result, by));
        try {
            return summaryRepository.save(entity);
        } catch (DataIntegrityViolationException e) {
            return summaryRepository.findByJobId(jobId).orElseThrow(() -> e);
        }
    }
}
