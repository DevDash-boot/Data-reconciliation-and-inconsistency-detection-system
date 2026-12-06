package com.example.recon.dashboard;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** 대조 Job 의 AI 요약 (캐시). Job 당 1행. job_id 는 FK 없이 값만 가진다 (JobCleanup 이 함께 지운다). (#68) */
@Entity
@Table(name = "job_ai_summary",
        uniqueConstraints = @UniqueConstraint(name = "uq_job_ai_summary_job", columnNames = "job_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class JobAiSummary {

    private static final int MAX_WATCH_POINTS = 3;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "job_id", nullable = false)
    private Long jobId;

    /** 비교한 직전 Job. 첫 실행이면 null */
    @Column(name = "previous_job_id")
    private Long previousJobId;

    @Column(nullable = false, length = 300)
    private String headline;

    @Column(nullable = false, length = 2000)
    private String summary;

    /** 확인할 것. 줄바꿈으로 구분 */
    @Column(name = "watch_points", length = 1000)
    private String watchPoints;

    @Column(name = "generated_by", nullable = false, length = 50)
    private String generatedBy;

    @Column(name = "generated_at", nullable = false)
    private LocalDateTime generatedAt;

    public JobAiSummary(Long jobId, Long previousJobId, JobSummaryResult result, String generatedBy) {
        this.jobId = jobId;
        apply(previousJobId, result, generatedBy);
    }

    public void apply(Long previousJobId, JobSummaryResult result, String generatedBy) {
        this.previousJobId = previousJobId;
        this.headline = cut(result.headline(), 300);
        this.summary = cut(result.summary(), 2000);
        List<String> points = result.watchPoints() == null ? List.of() : result.watchPoints().stream()
                .filter(p -> p != null && !p.isBlank())
                .map(p -> p.strip().replace('\n', ' '))
                .limit(MAX_WATCH_POINTS)
                .toList();
        this.watchPoints = cut(String.join("\n", points), 1000);
        this.generatedBy = generatedBy;
        this.generatedAt = LocalDateTime.now();
    }

    public List<String> watchPointList() {
        if (watchPoints == null || watchPoints.isBlank()) {
            return List.of();
        }
        return Arrays.stream(watchPoints.split("\n")).collect(Collectors.toList());
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
