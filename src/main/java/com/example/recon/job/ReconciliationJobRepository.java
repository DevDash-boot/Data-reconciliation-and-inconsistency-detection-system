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

    /** id 보다 앞선 Job 중 상태가 같은 가장 최근 것 (AI 요약의 비교 대상, #68) */
    Optional<ReconciliationJob> findFirstByStatusAndIdLessThanOrderByIdDesc(JobStatus status, Long id);
}
