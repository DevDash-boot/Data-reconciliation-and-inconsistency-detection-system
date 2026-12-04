package com.example.recon.dashboard;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface JobAiSummaryRepository extends JpaRepository<JobAiSummary, Long> {

    Optional<JobAiSummary> findByJobId(Long jobId);
}
