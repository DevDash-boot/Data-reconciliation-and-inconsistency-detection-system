package com.example.recon.job;

/** Job 이 SUCCESS 로 커밋된 뒤 발행된다. (AI 요약 #68 이 받는다) */
public record JobSucceededEvent(Long jobId) {
}
