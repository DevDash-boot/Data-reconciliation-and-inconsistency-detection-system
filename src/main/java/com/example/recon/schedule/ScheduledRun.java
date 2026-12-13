package com.example.recon.schedule;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 날짜별 정기 대조 기록 (#86). status 는 RUNNING / SUCCESS / FAILED */
public record ScheduledRun(LocalDate runDate, String status, Long jobId, int attempts, String lastError,
                           LocalDateTime updatedAt) {
}
