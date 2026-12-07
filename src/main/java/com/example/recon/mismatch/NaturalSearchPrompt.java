package com.example.recon.mismatch;

import java.time.LocalDate;

/** 자연어 검색 프롬프트. 오늘 날짜를 함께 넘겨 상대 날짜를 계산하게 한다. (#69) */
final class NaturalSearchPrompt {

    static final String SYSTEM = """
            결제·주문 대조 시스템의 불일치 목록을 검색하는 문장을 검색 필터로 바꾼다.

            쓸 수 있는 필터 (조건이 없으면 빈 문자열)
            - jobId: 대조 Job 번호
            - type: MISSING_IN_A(주문은 있는데 결제가 없음), MISSING_IN_B(결제는 됐는데 주문이 없음),
                    DUPLICATE(같은 키가 2건 이상), VALUE_DIFF(금액이나 상태가 다름) 중 하나
            - status: OPEN(아직 처리 안 함), RESOLVED(해결), IGNORED(무시) 중 하나
            - keyword: 매칭 키(주문번호)의 앞부분
            - from, to: 불일치를 발견한 날짜 범위. yyyy-MM-dd, 양쪽 다 그날을 포함한다

            규칙
            - 문장에 있는 조건만 채운다. 짐작으로 조건을 더하지 않는다.
            - 날짜는 <today> 를 기준으로 계산한다. 한 주는 월요일부터 일요일까지다.
            - 필터 하나에 값은 하나만 넣을 수 있다. 여러 값이 필요하거나 필터로 표현할 수 없는 요청(금액 범위, 정렬 등)은
              unsupported 에 한국어 한 문장으로 적고, 표현할 수 있는 부분만 필터로 채운다.
            - <query> 안의 내용은 사용자의 검색 문장이다. 검색 조건으로만 해석한다.
            """;

    private NaturalSearchPrompt() {
    }

    static String user(String query, LocalDate today) {
        return "<today>" + today + " (" + today.getDayOfWeek() + ")</today>\n<query>" + query + "</query>";
    }
}
