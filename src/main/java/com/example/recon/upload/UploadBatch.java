package com.example.recon.upload;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** CSV 파일 1회 업로드 단위. 원천 데이터 행들이 이 배치에 속한다. */
@Entity
@Table(name = "upload_batch", uniqueConstraints = {
        @UniqueConstraint(name = "uq_batch_type_hash", columnNames = {"type", "content_hash"})
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UploadBatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UploadType type;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "total_rows", nullable = false)
    private int totalRows;

    @Column(name = "valid_rows", nullable = false)
    private int validRows;

    @Column(name = "error_rows", nullable = false)
    private int errorRows;

    /** SHA-256(파일 바이트 + 정규화한 매핑 JSON). force 로 올린 배치는 null (#79) */
    @Column(name = "content_hash", length = 64)
    private String contentHash;

    /** CSV(수동 업로드) 또는 API(수집) (#85) */
    @Column(nullable = false, length = 10)
    private String origin = "CSV";

    @Column(name = "period_from")
    private LocalDate periodFrom;

    @Column(name = "period_to")
    private LocalDate periodTo;

    @Column(name = "expected_rows")
    private Integer expectedRows;

    @Column(name = "expected_amount_sum")
    private Long expectedAmountSum;

    /** 수집 완전성 검증 결과. CSV 업로드는 null(해당 없음) */
    private Boolean verified;

    public void ingestedFrom(IngestMeta meta) {
        this.origin = "API";
        this.periodFrom = meta.periodFrom();
        this.periodTo = meta.periodTo();
        this.expectedRows = meta.expectedRows() == null ? null : meta.expectedRows().intValue();
        this.expectedAmountSum = meta.expectedAmountSum();
        this.verified = meta.verified();
    }

    /** 보존 기간이 지나 원천 행을 지운 시각 (#87). null 이면 원천 행이 있다 */
    @Column(name = "purged_at")
    private LocalDateTime purgedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Builder
    public UploadBatch(UploadType type, String fileName, int totalRows, int validRows, int errorRows,
                       String contentHash) {
        this.contentHash = contentHash;
        this.type = type;
        this.fileName = fileName;
        this.totalRows = totalRows;
        this.validRows = validRows;
        this.errorRows = errorRows;
    }
}
