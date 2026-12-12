package com.example.recon.job;

/** 이어받기 결과 (#84). previousJobId 가 null 이면 비교할 직전 Job 이 없다. */
public record CarryOverResult(Long jobId, Long previousJobId, int resolved, int inherited) {
}
