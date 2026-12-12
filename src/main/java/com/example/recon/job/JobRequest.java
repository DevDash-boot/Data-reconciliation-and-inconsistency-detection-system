package com.example.recon.job;

/**
 * Job 실행 요청.
 *  - strategy : EXACT(기본) / AMOUNT_ONLY / NET
 *  - mode     : 실행 방식 (#14 에서 사용, 지금은 무시)
 *  - force    : 동일 Job 이 이미 있을 때 다시 계산할지 (#16 에서 사용, 지금은 무시)
 *  - periodFrom, periodTo : 대조 기간 yyyy-MM-dd, 양 끝 포함 (#77). 둘 다 비우면 배치 전체를 대조한다
 *  - graceMinutes : 기간 경계 유예(분), 0~1440, 기본 0 (#83). 기간이 있어야 한다
 */
public record JobRequest(Long paymentBatchId, Long orderBatchId, String strategy, String mode, Boolean force,
                         String periodFrom, String periodTo, Integer graceMinutes) {

    public JobRequest(Long paymentBatchId, Long orderBatchId, String strategy, String mode, Boolean force,
                      String periodFrom, String periodTo) {
        this(paymentBatchId, orderBatchId, strategy, mode, force, periodFrom, periodTo, null);
    }

    public JobRequest(Long paymentBatchId, Long orderBatchId, String strategy, String mode, Boolean force) {
        this(paymentBatchId, orderBatchId, strategy, mode, force, null, null);
    }

    public static JobRequest of(Long paymentBatchId, Long orderBatchId, String strategy) {
        return new JobRequest(paymentBatchId, orderBatchId, strategy, null, null);
    }

    public boolean forceRun() {
        return Boolean.TRUE.equals(force);
    }
}
