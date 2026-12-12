package com.example.recon.mismatch;

import com.example.recon.job.ReconciliationJob;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * 대조 결과로 발견된 불일치 1건.
 * 도메인 규칙: 한 Job 안에서 키 하나당 불일치는 1건만 기록한다. (UNIQUE job_id + match_key)
 */
@Entity
@Table(name = "mismatch",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_mismatch_job_key", columnNames = {"job_id", "match_key"})
        },
        indexes = {
                @Index(name = "idx_mismatch_job_type", columnList = "job_id, type"),
                @Index(name = "idx_mismatch_job_status", columnList = "job_id, status")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Mismatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "job_id", nullable = false)
    private ReconciliationJob job;

    @Column(name = "match_key", nullable = false, length = 100)
    private String matchKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MismatchType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MismatchStatus status;

    /** 상세 내용(JSON 문자열). 예: {"amount":{"a":50000,"b":45000}} */
    @Column(name = "diff_detail", length = 2000)
    private String diffDetail;

    /** 상대편 데이터가 아직 안 들어왔을 수 있는 건 (#83) */
    @Column(nullable = false)
    private boolean tentative;

    @Column(name = "tentative_reason", length = 20)
    private String tentativeReason;

    /** 같은 범위에서 이 키가 처음 불일치로 잡힌 Job (#84). 이어 보지 않는 Job 은 null */
    @Column(name = "first_seen_job_id")
    private Long firstSeenJobId;

    // ---- 처리 정보 (#19 에서 사용) ----
    @Column(name = "resolved_by", length = 50)
    private String resolvedBy;

    @Column(name = "resolved_at")
    private LocalDateTime resolvedAt;

    @Column(length = 500)
    private String memo;

    /** 처리 사유 코드 (#81). OPEN 이면 null */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private MismatchReason reason;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    void firstSeenIn(Long jobId) {
        this.firstSeenJobId = jobId;
    }

    /** 재실행으로 대체된 불일치의 처리 정보를 그대로 가져온다. 처리자·처리 시각은 원래 사람의 것이다. (#80) */
    void inheritFrom(Mismatch previous) {
        this.status = previous.status;
        this.resolvedBy = previous.resolvedBy;
        this.resolvedAt = previous.resolvedAt;
        this.memo = previous.memo;
        this.reason = previous.reason;
        this.firstSeenJobId = previous.firstSeenJobId;
    }

    @Builder
    public Mismatch(ReconciliationJob job, String matchKey, MismatchType type, String diffDetail) {
        this.job = job;
        this.matchKey = matchKey;
        this.type = type;
        this.diffDetail = diffDetail;
        this.status = MismatchStatus.OPEN;
    }

    /**
     * 상태를 바꾼다. 전이 규칙 검증은 호출하는 서비스가 한다. (MismatchStatus.canTransitionTo)
     * OPEN 으로 되돌리면 처리자/처리 시각을 비운다.
     */
    public void changeStatus(MismatchStatus to, String by, String memo, MismatchReason reason) {
        this.status = to;
        this.reason = reason;
        if (to == MismatchStatus.OPEN) {
            this.resolvedBy = null;
            this.resolvedAt = null;
        } else {
            this.resolvedBy = by;
            this.resolvedAt = LocalDateTime.now();
        }
        if (memo != null) {
            this.memo = memo;
        }
    }
}
