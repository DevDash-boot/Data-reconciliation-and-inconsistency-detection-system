package com.example.recon.mismatch;

/** AI 가 제안하는 최종 처리 방향. 상태를 바꾸지는 않는다. (#67) */
public enum AiRecommendation {
    /** 실제로 맞춰야 할 차이. 데이터를 바로잡은 뒤 RESOLVED 로 처리 */
    RESOLVED,
    /** 정상 업무 흐름에서 생기는 차이라 처리할 필요가 없어 보임 → IGNORED */
    IGNORED,
    /** 주어진 정보만으로는 판단하기 어려움 → OPEN 유지, 사람이 확인 */
    KEEP_OPEN
}
