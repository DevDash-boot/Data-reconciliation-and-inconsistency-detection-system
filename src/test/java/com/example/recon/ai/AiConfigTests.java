package com.example.recon.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiConfigTests {

    @Test
    @DisplayName("꺼져 있으면 키가 있어도 DisabledAiClient")
    void disabledWhenFlagOff() {
        AiClient client = AiConfig.create(false, "sk-test", "claude-opus-5-5", 16000);
        assertThat(client).isInstanceOf(DisabledAiClient.class);
        assertThat(client.isEnabled()).isFalse();
    }

    @Test
    @DisplayName("켜져 있어도 키가 없으면 DisabledAiClient")
    void disabledWithoutKey() {
        assertThat(AiConfig.create(true, "", "claude-opus-5-5", 16000)).isInstanceOf(DisabledAiClient.class);
        assertThat(AiConfig.create(true, null, "claude-opus-5-5", 16000)).isInstanceOf(DisabledAiClient.class);
    }

    @Test
    @DisplayName("켜져 있고 키가 있으면 ClaudeAiClient (네트워크 호출은 하지 않음)")
    void enabledWithKey() {
        AiClient client = AiConfig.create(true, "sk-test", "claude-opus-5-5", 16000);
        assertThat(client).isInstanceOf(ClaudeAiClient.class);
        assertThat(client.isEnabled()).isTrue();
    }

    @Test
    @DisplayName("DisabledAiClient 를 부르면 AiUnavailableException")
    void disabledClientThrows() {
        assertThatThrownBy(() -> new DisabledAiClient().ask("s", "u", String.class))
                .isInstanceOf(AiUnavailableException.class);
    }
}
