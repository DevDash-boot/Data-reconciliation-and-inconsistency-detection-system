package com.example.recon.mismatch;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface MismatchAiAnalysisRepository extends JpaRepository<MismatchAiAnalysis, Long> {

    Optional<MismatchAiAnalysis> findByMismatchId(Long mismatchId);
}
