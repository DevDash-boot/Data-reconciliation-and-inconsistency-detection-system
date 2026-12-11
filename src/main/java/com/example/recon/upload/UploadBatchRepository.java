package com.example.recon.upload;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UploadBatchRepository extends JpaRepository<UploadBatch, Long> {

    /** 같은 내용으로 이미 적재한 배치 (#79) */
    Optional<UploadBatch> findByTypeAndContentHash(UploadType type, String contentHash);

    /** 해당 유형의 가장 최근 업로드 배치 */
    Optional<UploadBatch> findFirstByTypeOrderByIdDesc(UploadType type);
}
