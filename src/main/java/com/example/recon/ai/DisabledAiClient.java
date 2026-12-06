package com.example.recon.ai;

/** AI 기능이 꺼져 있을 때 쓰는 구현. 부르면 항상 AiUnavailableException. */
public class DisabledAiClient implements AiClient {

    @Override
    public boolean isEnabled() {
        return false;
    }

    @Override
    public <T> T ask(String system, String user, Class<T> responseType) {
        throw new AiUnavailableException();
    }
}
