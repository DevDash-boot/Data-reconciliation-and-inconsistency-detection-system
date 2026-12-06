package com.example.recon.ai;

/** AI 호출이 실패했다. (네트워크·API 오류, 거절, 응답 잘림) → 502 */
public class AiCallException extends RuntimeException {

    public AiCallException(String message) {
        super(message);
    }

    public AiCallException(String message, Throwable cause) {
        super(message, cause);
    }
}
