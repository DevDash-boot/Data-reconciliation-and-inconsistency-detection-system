package com.example.recon.job;

/** Job 이 FAILED 로 커밋된 뒤 발행된다. (알림 #82 가 받는다) */
public record JobFailedEvent(Long jobId) {
}
