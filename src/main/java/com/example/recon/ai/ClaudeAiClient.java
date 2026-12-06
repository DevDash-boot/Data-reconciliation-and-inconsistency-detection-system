package com.example.recon.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.errors.AnthropicException;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.anthropic.models.beta.messages.StructuredMessage;
import com.anthropic.models.beta.messages.StructuredMessageCreateParams;
import lombok.extern.slf4j.Slf4j;

/**
 * Claude API 구현 (공식 Java SDK).
 * - structured outputs: 응답을 responseType 의 JSON 스키마로 강제하고 SDK 가 record 로 바꿔 준다.
 * - 서버 측 fallback(fallbacks: "default"): 안전 분류기가 거절하면 서버가 다른 모델로 다시 시도한다.
 *   이 기능이 beta 라서 beta 엔드포인트를 쓴다.
 */
@Slf4j
public class ClaudeAiClient implements AiClient {

    static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";

    private final AnthropicClient client;
    private final String model;
    private final long maxTokens;

    public ClaudeAiClient(AnthropicClient client, String model, long maxTokens) {
        this.client = client;
        this.model = model;
        this.maxTokens = maxTokens;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public <T> T ask(String system, String user, Class<T> responseType) {
        StructuredMessageCreateParams<T> params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(maxTokens)
                .system(system)
                .addUserMessage(user)
                .outputConfig(responseType)
                .addBeta(FALLBACK_BETA)
                .fallbacksDefault()
                .build();

        StructuredMessage<T> response;
        try {
            response = client.beta().messages().create(params);
        } catch (AnthropicException e) {
            log.warn("AI 호출 실패: {}", e.getMessage());
            throw new AiCallException("AI 호출에 실패했습니다: " + e.getMessage(), e);
        }

        BetaStopReason stopReason = response.stopReason().orElse(null);
        if (BetaStopReason.REFUSAL.equals(stopReason)) {
            throw new AiCallException("AI 가 이 요청에 답하지 않았습니다 (refusal)");
        }
        if (BetaStopReason.MAX_TOKENS.equals(stopReason)) {
            throw new AiCallException("AI 응답이 길이 제한에 걸려 잘렸습니다");
        }
        return response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(text -> text.text())
                .findFirst()
                .orElseThrow(() -> new AiCallException("AI 응답에 결과가 없습니다"));
    }
}
