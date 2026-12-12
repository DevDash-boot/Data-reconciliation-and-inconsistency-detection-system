package com.example.recon.job;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ReconciliationJobRepository extends JpaRepository<ReconciliationJob, Long> {

    List<ReconciliationJob> findTop50ByOrderByIdDesc();

    List<ReconciliationJob> findTop50ByStatusNotOrderByIdDesc(JobStatus status);

    /** 주어진 Job 이 대체한(대체하는 중인) Job (#80) */
    Optional<ReconciliationJob> findBySupersededByJobId(Long jobId);

    List<ReconciliationJob> findAllBySupersededByJobId(Long jobId);

    /** PENDING / RUNNING / SUCCESS 인 동일 Job (active_key UNIQUE 라서 최대 1건) */
    Optional<ReconciliationJob> findByActiveKey(String activeKey);

    /** 같은 범위의 직전 Job (#84). SUPERSEDED 는 상태 조건으로 빠진다 */
    Optional<ReconciliationJob> findFirstByScopeKeyAndStatusAndIdLessThanOrderByIdDesc(String scopeKey, JobStatus status, Long id);

    /** 처음 발견한 Job 을 잇는 대상 (#84). 강제 재실행은 대체된 Job 에서 이어 적어야 한다 */
    Optional<ReconciliationJob> findFirstByScopeKeyAndStatusInAndIdLessThanOrderByIdDesc(
            String scopeKey, List<JobStatus> statuses, Long id);

    /** id 보다 앞선 Job 중 상태가 같은 가장 최근 것 (AI 요약의 비교 대상, #68) */
    Optional<ReconciliationJob> findFirstByStatusAndIdLessThanOrderByIdDesc(JobStatus status, Long id);
}
