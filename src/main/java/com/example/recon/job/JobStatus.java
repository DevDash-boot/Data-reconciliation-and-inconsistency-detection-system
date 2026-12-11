package com.example.recon.job;

public enum JobStatus {
    PENDING,
    RUNNING,
    SUCCESS,
    FAILED,
    /** force 재실행으로 새 Job 에 대체됨. 결과와 이력은 남는다 (#80) */
    SUPERSEDED
}
