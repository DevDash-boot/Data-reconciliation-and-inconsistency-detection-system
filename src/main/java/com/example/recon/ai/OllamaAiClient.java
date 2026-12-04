package com.example.recon.ai;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ollama(로컬 모델) 구현. 무료이고 데이터가 이 PC(또는 지정한 Ollama 서버) 밖으로 나가지 않는다.
 * - POST {baseUrl}/api/chat 에 format=JSON 스키마를 넘겨 응답을 스키마 모양으로 받는다.
 * - 작은 모델은 스키마를 어길 수 있으므로 서버에서 다시 엄격하게 읽는다.
 *   필드가 빠지거나 null 이거나 enum 값이 틀리면 AiCallException (502). 기능별 검증은 그 뒤에 그대로 한다.
 */
@Slf4j
public class OllamaAiClient implements AiClient {

    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
            .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
            .build();

    private final HttpClient http;
    private final URI chatUri;
    private final String model;
    private final Duration timeout;
    private final int contextTokens;
    private final int maxTokens;

    public OllamaAiClient(String baseUrl, String model, Duration timeout, int contextTokens, int maxTokens) {
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        this.chatUri = URI.create(baseUrl.replaceAll("/+$", "") + "/api/chat");
        this.model = model;
        this.timeout = timeout;
        this.contextTokens = contextTokens;
        this.maxTokens = maxTokens;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public <T> T ask(String system, String user, Class<T> responseType) {
        Map<String, Object> schema = JsonSchemas.of(responseType);
        HttpResponse<String> response = send(body(system, user, schema));
        if (response.statusCode() != 200) {
            throw new AiCallException("Ollama 호출에 실패했습니다 (HTTP " + response.statusCode() + "): "
                    + shorten(response.body()));
        }
        JsonNode root;
        try {
            root = JSON.readTree(response.body());
        } catch (JacksonException e) {
            throw new AiCallException("Ollama 응답을 읽을 수 없습니다", e);
        }
        if ("length".equals(root.path("done_reason").asString(""))) {
            throw new AiCallException("AI 응답이 길이 제한에 걸려 잘렸습니다");
        }
        String content = root.path("message").path("content").asString("");
        if (content.isBlank()) {
            throw new AiCallException("AI 응답에 결과가 없습니다");
        }
        try {
            return JSON.readValue(content, responseType);
        } catch (JacksonException e) {
            log.warn("Ollama 응답이 스키마와 맞지 않음: {}", shorten(content));
            throw new AiCallException("AI 응답 형식이 맞지 않습니다. 다시 시도하거나 더 큰 모델을 쓰세요", e);
        }
    }

    private String body(String system, String user, Map<String, Object> schema) {
        // 작은 모델이 스키마를 더 잘 따르도록 시스템 프롬프트에도 스키마를 적는다
        String schemaJson = JSON.writeValueAsString(schema);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", false);
        body.put("format", schema);
        body.put("options", Map.of("temperature", 0, "num_ctx", contextTokens, "num_predict", maxTokens));
        body.put("messages", List.of(
                Map.of("role", "system", "content",
                        system + "\n\n응답은 아래 JSON 스키마를 따르는 JSON 객체 하나로만 한다.\n" + schemaJson),
                Map.of("role", "user", "content", user)));
        return JSON.writeValueAsString(body);
    }

    private HttpResponse<String> send(String body) {
        HttpRequest request = HttpRequest.newBuilder(chatUri)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            log.warn("Ollama 호출 실패: {}", e.toString());
            throw new AiCallException("Ollama 서버(" + chatUri.getHost() + ":" + chatUri.getPort()
                    + ")에 연결할 수 없거나 응답이 늦습니다. ollama serve 가 실행 중인지 확인하세요", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiCallException("Ollama 호출이 중단되었습니다", e);
        }
    }

    private static String shorten(String s) {
        if (s == null) {
            return "";
        }
        return s.length() <= 300 ? s : s.substring(0, 300) + "…";
    }
}
