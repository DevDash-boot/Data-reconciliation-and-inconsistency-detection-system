package com.example.recon.ai;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * recon.ai.enabled 가 true 이고 API 키가 있을 때만 실제 클라이언트를 만든다.
 * 둘 중 하나라도 없으면 DisabledAiClient (기존 기능은 그대로 동작).
 */
@Slf4j
@Configuration
@EnableAsync   // Job 완료 후 AI 요약을 Job 응답과 분리해서 만든다 (#68)
public class AiConfig {

    @Bean
    AiClient aiClient(@Value("${recon.ai.enabled:false}") boolean enabled,
                      @Value("${recon.ai.api-key:}") String apiKey,
                      @Value("${recon.ai.model:claude-opus-5-5}") String model,
                      @Value("${recon.ai.max-tokens:16000}") long maxTokens) {
        return create(enabled, apiKey, model, maxTokens);
    }

    static AiClient create(boolean enabled, String apiKey, String model, long maxTokens) {
        if (!enabled) {
            log.info("AI 기능 꺼짐 (recon.ai.enabled=false)");
            return new DisabledAiClient();
        }
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("AI_ENABLED=true 지만 ANTHROPIC_API_KEY 가 없어 AI 기능을 끕니다");
            return new DisabledAiClient();
        }
        log.info("AI 기능 켜짐 (model={})", model);
        return new ClaudeAiClient(AnthropicOkHttpClient.builder().apiKey(apiKey).build(), model, maxTokens);
    }
}
