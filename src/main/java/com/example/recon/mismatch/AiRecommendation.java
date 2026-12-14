package com.example.recon.mismatch;

/** AI 가 제안하는 최종 처리 방향. 상태를 바꾸지는 않는다. (#67) */
public enum AiRecommendation {
    /** 실제로 맞춰야 할 차이. 데이터를 바로잡은 뒤 RESOLVED 로 처리 */
    RESOLVED,
    /** 무시. AI 권장값으로는 받지 않는다 ({@link #fromAi}). 무시는 사람이 사유를 골라 직접 한다. */
    IGNORED,
    /** 주어진 정보만으로는 판단하기 어려움 → OPEN 유지, 사람이 확인 */
    KEEP_OPEN;

    /**
     * AI 가 준 값을 저장할 값으로 바꾼다. (#111)
     * AI 는 diff 값만 보므로 무시해도 되는 정상 차이인지 확인할 수 없다. 무시 권장과 빈 값은 KEEP_OPEN 이 된다.
     */
    static AiRecommendation fromAi(AiRecommendation value) {
        return value == null || value == IGNORED ? KEEP_OPEN : value;
    }
}
