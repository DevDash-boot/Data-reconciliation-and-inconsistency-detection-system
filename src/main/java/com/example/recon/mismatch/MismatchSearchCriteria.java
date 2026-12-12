package com.example.recon.mismatch;

import java.time.LocalDate;

/**
 * 모든 조건은 선택. null 이면 조건 없음.
 * keyword 는 매칭 키의 "앞부분 일치".
 * includeSuperseded 가 false 면 대체된 Job 의 불일치를 뺀다. jobId 를 직접 지정하면 그 Job 은 항상 보여 준다. (#80)
 * tentative: false(기본)면 확정 건만, true 면 보류 건만, null 이면 둘 다 (#83)
 * from / to 는 발견 시각(created_at)의 날짜 범위 (둘 다 그날을 포함한다).
 */
public record MismatchSearchCriteria(Long jobId, MismatchType type, MismatchStatus status, String keyword,
                                     LocalDate from, LocalDate to, boolean includeSuperseded, Boolean tentative) {

    public MismatchSearchCriteria(Long jobId, MismatchType type, MismatchStatus status, String keyword,
                                  LocalDate from, LocalDate to, boolean includeSuperseded) {
        this(jobId, type, status, keyword, from, to, includeSuperseded, Boolean.FALSE);
    }

    public MismatchSearchCriteria(Long jobId, MismatchType type, MismatchStatus status, String keyword,
                                  LocalDate from, LocalDate to) {
        this(jobId, type, status, keyword, from, to, false);
    }

    /** 기간 조건 없이 쓰는 생성자 */
    public MismatchSearchCriteria(Long jobId, MismatchType type, MismatchStatus status, String keyword) {
        this(jobId, type, status, keyword, null, null);
    }
}
