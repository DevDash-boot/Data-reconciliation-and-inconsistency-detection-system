package com.example.recon.mismatch;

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
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 불일치 1건에 대한 AI 원인 분석 결과 (캐시). 불일치당 1행. (#67)
 * mismatch_id 는 상태 변경 이력과 같은 이유로 FK 를 걸지 않는다. (JobCleanup 이 함께 지운다)
 */
@Entity
@Table(name = "mismatch_ai_analysis",
        uniqueConstraints = @UniqueConstraint(name = "uq_ai_analysis_mismatch", columnNames = "mismatch_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MismatchAiAnalysis {

    static final int CAUSE_MAX = 1000;
    static final int EVIDENCE_MAX = 2000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "mismatch_id", nullable = false)
    private Long mismatchId;

    @Column(nullable = false, length = CAUSE_MAX)
    private String cause;

    @Column(length = EVIDENCE_MAX)
    private String evidence;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AiRecommendation recommendation;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private AiConfidence confidence;

    @Column(name = "analyzed_by", nullable = false, length = 50)
    private String analyzedBy;

    @Column(name = "analyzed_at", nullable = false)
    private LocalDateTime analyzedAt;

    public MismatchAiAnalysis(Long mismatchId, MismatchAnalysisResult result, String analyzedBy) {
        this.mismatchId = mismatchId;
        apply(result, analyzedBy);
    }

    /** 다시 분석한 결과로 덮어쓴다. */
    public void apply(MismatchAnalysisResult result, String analyzedBy) {
        this.cause = cut(result.cause(), CAUSE_MAX);
        this.evidence = cut(result.evidence(), EVIDENCE_MAX);
        this.recommendation = AiRecommendation.fromAi(result.recommendation());
        // 막은 권장값에 붙어 온 확신도는 근거가 없으므로 낮춘다
        this.confidence = result.confidence() == null || result.recommendation() == AiRecommendation.IGNORED
                ? AiConfidence.LOW : result.confidence();
        this.analyzedBy = analyzedBy;
        this.analyzedAt = LocalDateTime.now();
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
