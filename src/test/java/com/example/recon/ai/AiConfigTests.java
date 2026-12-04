package com.example.recon.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 설정 조합별로 어떤 클라이언트가 만들어지는지. 네트워크 호출은 하지 않는다 */
class AiConfigTests {

    private static AiClient create(boolean enabled, String provider, String apiKey) {
        return AiConfig.create(new AiConfig.Settings(enabled, provider, apiKey, "claude-opus-5-5", 16000,
                "http://localhost:11434", "qwen2.5:7b", Duration.ofSeconds(180), 8192, 2048));
    }

    @Test
    @DisplayName("꺼져 있으면 provider·키와 상관없이 DisabledAiClient")
    void disabledWhenFlagOff() {
        AiClient client = create(false, "claude", "sk-test");
        assertThat(client).isInstanceOf(DisabledAiClient.class);
        assertThat(client.isEnabled()).isFalse();
        assertThat(create(false, "ollama", "")).isInstanceOf(DisabledAiClient.class);
    }

    @Test
    @DisplayName("ollama 는 키 없이 켜진다")
    void ollamaWithoutKey() {
        AiClient client = create(true, "ollama", "");
        assertThat(client).isInstanceOf(OllamaAiClient.class);
        assertThat(client.isEnabled()).isTrue();
        assertThat(create(true, " OLLAMA ", null)).isInstanceOf(OllamaAiClient.class);
    }

    @Test
    @DisplayName("claude 는 키가 없으면 DisabledAiClient, 있으면 ClaudeAiClient")
    void claudeNeedsKey() {
        assertThat(create(true, "claude", "")).isInstanceOf(DisabledAiClient.class);
        assertThat(create(true, "claude", null)).isInstanceOf(DisabledAiClient.class);
        AiClient client = create(true, "claude", "sk-test");
        assertThat(client).isInstanceOf(ClaudeAiClient.class);
        assertThat(client.isEnabled()).isTrue();
    }

    @Test
    @DisplayName("알 수 없는 provider 면 DisabledAiClient")
    void unknownProvider() {
        assertThat(create(true, "gpt", "sk-test")).isInstanceOf(DisabledAiClient.class);
        assertThat(create(true, null, "sk-test")).isInstanceOf(DisabledAiClient.class);
    }

    @Test
    @DisplayName("DisabledAiClient 를 부르면 AiUnavailableException")
    void disabledClientThrows() {
        assertThatThrownBy(() -> new DisabledAiClient().ask("s", "u", String.class))
                .isInstanceOf(AiUnavailableException.class);
    }
}
