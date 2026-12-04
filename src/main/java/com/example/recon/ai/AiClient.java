package com.example.recon.ai;

/**
 * AI 호출 창구. 기능 코드는 이 인터페이스만 안다. (ADR-009)
 * 응답은 JSON 스키마(structured outputs)로 받아 responseType 의 record 로 돌려준다.
 */
public interface AiClient {

    /** 설정이 켜져 있고 키가 있으면 true. 화면에서 AI 버튼을 보일지 정할 때 쓴다. */
    boolean isEnabled();

    /**
     * @throws AiUnavailableException AI 기능이 꺼져 있을 때
     * @throws AiCallException        호출 실패, 거절(refusal), 응답이 잘렸을 때
     */
    <T> T ask(String system, String user, Class<T> responseType);
}
