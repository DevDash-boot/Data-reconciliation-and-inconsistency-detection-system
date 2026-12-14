package com.example.recon.job;

import com.example.recon.common.exception.ConflictException;
import com.example.recon.common.exception.NotFoundException;
import com.example.recon.mismatch.MismatchStatusService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 같은 범위(전략 + 기간)의 직전 성공 Job 과 비교해 해소·이어받기를 한다. (#84, ADR-012)
 * 대조 판정은 바꾸지 않는 상태 관리이며, 두 Job 의 결과만으로 정해진다.
 */
@Service
@RequiredArgsConstructor
public class CarryOverService {

    private final ReconciliationJobRepository jobRepository;
    private final MismatchStatusService statusService;

    @Transactional
    public CarryOverResult carryOver(Long jobId) {
        ReconciliationJob job = jobRepository.findById(jobId)
                .orElseThrow(() -> new NotFoundException("Job 을 찾을 수 없습니다: " + jobId));
        if (job.getStatus() != JobStatus.SUCCESS) {
            throw new ConflictException("성공한 Job 만 이어받을 수 있습니다: " + jobId + " (" + job.getStatus() + ")");
        }
        if (job.getScopeKey() == null) {
            return new CarryOverResult(jobId, null, 0, 0);
        }
        Long previousId = jobRepository.findFirstByScopeKeyAndStatusAndIdLessThanOrderByIdDesc(
                job.getScopeKey(), JobStatus.SUCCESS, jobId).map(ReconciliationJob::getId).orElse(null);
        Long seenBeforeId = jobRepository.findFirstByScopeKeyAndStatusInAndIdLessThanOrderByIdDesc(
                        job.getScopeKey(), List.of(JobStatus.SUCCESS, JobStatus.SUPERSEDED), jobId)
                .map(ReconciliationJob::getId).orElse(null);
        statusService.markFirstSeen(seenBeforeId, jobId);
        if (previousId == null) {
            return new CarryOverResult(jobId, null, 0, 0);
        }
        int resolved = statusService.resolveGone(previousId, jobId);
        int inherited = statusService.inherit(previousId, jobId, "Job #" + previousId + " 의 처리 이어받음");
        // 직전 Job 을 남겨 두면 남은 OPEN 이 두 Job 에 겹쳐 보인다. 이어받기와 같은 트랜잭션이라 실패하면 그대로 남는다 (#116)
        jobRepository.findById(previousId).ifPresent(previous -> {
            previous.markSuperseded();
            previous.supersededBy(jobId);
        });
        return new CarryOverResult(jobId, previousId, resolved, inherited);
    }
}
