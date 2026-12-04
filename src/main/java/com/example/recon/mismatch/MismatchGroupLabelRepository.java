package com.example.recon.mismatch;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MismatchGroupLabelRepository extends JpaRepository<MismatchGroupLabel, Long> {

    List<MismatchGroupLabel> findByJobId(Long jobId);
}
