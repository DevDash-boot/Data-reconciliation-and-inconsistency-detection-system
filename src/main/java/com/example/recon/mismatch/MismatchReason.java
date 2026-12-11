package com.example.recon.mismatch;

/** 처리 사유 코드 (#81). IGNORED 로 바꿀 때는 필수. 집계 일관성을 위해 목록을 고정한다. */
public enum MismatchReason {
    TIMING("시차 (다음 날 해소 예상)"),
    TEST_ORDER("테스트·내부 거래"),
    MANUAL_ADJUSTED("수기 정정 완료"),
    KNOWN_ISSUE("알려진 시스템 이슈"),
    DUPLICATE_SOURCE("원천 중복 적재"),
    OTHER("기타 (메모 필수)");

    private final String label;

    MismatchReason(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
