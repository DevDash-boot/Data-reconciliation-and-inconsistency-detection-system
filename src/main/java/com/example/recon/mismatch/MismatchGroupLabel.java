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

/** 규칙 그룹(job_id + group_key)에 AI 가 붙인 이름 (캐시). 그룹 자체는 저장하지 않고 매번 규칙으로 계산한다. (#70) */
@Entity
@Table(name = "mismatch_group_label",
        uniqueConstraints = @UniqueConstraint(name = "uq_group_label_job_key", columnNames = {"job_id", "group_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MismatchGroupLabel {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "job_id", nullable = false)
    private Long jobId;

    @Column(name = "group_key", nullable = false, length = 300)
    private String groupKey;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(length = 500)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AiRecommendation recommendation;

    @Column(name = "generated_at", nullable = false)
    private LocalDateTime generatedAt;

    public MismatchGroupLabel(Long jobId, String groupKey, GroupLabelResult.Label label) {
        this.jobId = jobId;
        this.groupKey = groupKey;
        apply(label);
    }

    public void apply(GroupLabelResult.Label label) {
        this.name = cut(label.name(), 100);
        this.description = cut(label.description(), 500);
        this.recommendation = label.recommendation() == null ? AiRecommendation.KEEP_OPEN : label.recommendation();
        this.generatedAt = LocalDateTime.now();
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
