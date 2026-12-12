package com.example.recon.mismatch;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MismatchStatusHistoryRepository extends JpaRepository<MismatchStatusHistory, Long> {

    List<MismatchStatusHistory> findByMismatchIdOrderByIdAsc(Long mismatchId);

    boolean existsByMismatchId(Long mismatchId);

    boolean existsByMismatchIdAndActorTypeAndToStatus(Long mismatchId, ActorType actorType, MismatchStatus toStatus);
}
