package com.example.recon.ai;

/** AI 기능이 꺼져 있다. (AI_ENABLED 또는 ANTHROPIC_API_KEY 없음) → 503 */
public class AiUnavailableException extends RuntimeException {

    public AiUnavailableException() {
        super("AI 기능이 꺼져 있습니다. .env 에 AI_ENABLED=true 와 ANTHROPIC_API_KEY 를 설정하세요");
    }
}
