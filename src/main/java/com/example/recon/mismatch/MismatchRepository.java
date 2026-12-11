package com.example.recon.mismatch;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface MismatchRepository extends JpaRepository<Mismatch, Long>, MismatchQueryRepository {

    List<Mismatch> findByJobId(Long jobId);

    List<Mismatch> findByJobIdAndStatusNot(Long jobId, MismatchStatus status);

    List<Mismatch> findByJobIdAndMatchKeyIn(Long jobId, Collection<String> matchKeys);

    long countByJobIdAndType(Long jobId, MismatchType type);
}
