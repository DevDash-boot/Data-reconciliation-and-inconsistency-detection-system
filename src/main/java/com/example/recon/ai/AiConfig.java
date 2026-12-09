package com.example.recon.ai;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

import java.time.Duration;

/**
 * recon.ai.enabled=true 일 때 recon.ai.provider 로 고른 클라이언트를 만든다.
 * - ollama (기본): 로컬 모델. 키가 필요 없고 무료
 * - claude: Anthropic API. 키(ANTHROPIC_API_KEY)가 없으면 꺼진다
 * 꺼져 있으면 DisabledAiClient (기존 기능은 그대로 동작).
 */
@Slf4j
@Configuration
@EnableAsync   // Job 완료 후 AI 요약을 Job 응답과 분리해서 만든다 (#68)
public class AiConfig {

    /** 설정 묶음. 테스트에서 직접 만든다 */
    record Settings(boolean enabled, String provider,
                    String claudeApiKey, String claudeModel, long claudeMaxTokens,
                    String ollamaBaseUrl, String ollamaModel, Duration ollamaTimeout,
                    int ollamaContextTokens, int ollamaMaxTokens) {
    }

    @Bean
    AiClient aiClient(@Value("${recon.ai.enabled:false}") boolean enabled,
                      @Value("${recon.ai.provider:ollama}") String provider,
                      @Value("${recon.ai.claude.api-key:}") String apiKey,
                      @Value("${recon.ai.claude.model:claude-opus-5-5}") String claudeModel,
                      @Value("${recon.ai.claude.max-tokens:16000}") long claudeMaxTokens,
                      @Value("${recon.ai.ollama.base-url:http://localhost:11434}") String ollamaBaseUrl,
                      @Value("${recon.ai.ollama.model:qwen2.5:7b}") String ollamaModel,
                      @Value("${recon.ai.ollama.timeout:180s}") Duration ollamaTimeout,
                      @Value("${recon.ai.ollama.context-tokens:8192}") int ollamaContextTokens,
                      @Value("${recon.ai.ollama.max-tokens:2048}") int ollamaMaxTokens) {
        return create(new Settings(enabled, provider, apiKey, claudeModel, claudeMaxTokens,
                ollamaBaseUrl, ollamaModel, ollamaTimeout, ollamaContextTokens, ollamaMaxTokens));
    }

    static AiClient create(Settings s) {
        if (!s.enabled()) {
            log.info("AI 기능 꺼짐 (recon.ai.enabled=false)");
            return new DisabledAiClient();
        }
        String provider = s.provider() == null ? "" : s.provider().trim().toLowerCase();
        switch (provider) {
            case "ollama" -> {
                log.info("AI 기능 켜짐 (provider=ollama, url={}, model={})", s.ollamaBaseUrl(), s.ollamaModel());
                return new OllamaAiClient(s.ollamaBaseUrl(), s.ollamaModel(), s.ollamaTimeout(),
                        s.ollamaContextTokens(), s.ollamaMaxTokens());
            }
            case "claude" -> {
                if (s.claudeApiKey() == null || s.claudeApiKey().isBlank()) {
                    log.warn("AI_PROVIDER=claude 지만 ANTHROPIC_API_KEY 가 없어 AI 기능을 끕니다");
                    return new DisabledAiClient();
                }
                log.info("AI 기능 켜짐 (provider=claude, model={})", s.claudeModel());
                return new ClaudeAiClient(AnthropicOkHttpClient.builder().apiKey(s.claudeApiKey()).build(),
                        s.claudeModel(), s.claudeMaxTokens());
            }
            default -> {
                log.warn("알 수 없는 AI_PROVIDER={} (ollama 또는 claude). AI 기능을 끕니다", s.provider());
                return new DisabledAiClient();
            }
        }
    }
}
