package com.example.recon.ai;

import com.example.recon.mismatch.AiRecommendation;
import com.example.recon.mismatch.GroupLabelResult;
import com.example.recon.mismatch.MismatchAnalysisResult;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 로컬 가짜 Ollama 서버로 요청 모양과 응답 처리를 확인한다. 실제 모델은 부르지 않는다 */
class OllamaAiClientTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private HttpServer server;
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String responseBody = "";
    private OllamaAiClient client;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", ex -> {
            requestBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(status, out.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        client = new OllamaAiClient("http://127.0.0.1:" + server.getAddress().getPort() + "/", "test-model",
                Duration.ofSeconds(5), 8192, 2048);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void reply(String content, String doneReason) {
        responseBody = JSON.writeValueAsString(Map.of(
                "model", "test-model",
                "message", Map.of("role", "assistant", "content", content),
                "done", true,
                "done_reason", doneReason));
    }

    @Test
    @DisplayName("요청: 모델, stream=false, temperature 0, 응답 record 의 JSON 스키마를 format 으로 보낸다")
    void requestShape() {
        reply("{\"cause\":\"원인\",\"evidence\":\"근거\",\"recommendation\":\"RESOLVED\",\"confidence\":\"HIGH\"}", "stop");

        client.ask("시스템", "사용자", MismatchAnalysisResult.class);

        JsonNode req = JSON.readTree(requestBody.get());
        assertThat(req.path("model").asString()).isEqualTo("test-model");
        assertThat(req.path("stream").asBoolean()).isFalse();
        assertThat(req.path("options").path("temperature").asInt()).isZero();
        assertThat(req.path("options").path("num_ctx").asInt()).isEqualTo(8192);
        JsonNode format = req.path("format");
        assertThat(format.path("type").asString()).isEqualTo("object");
        assertThat(format.path("required")).hasSize(4);
        assertThat(format.path("properties").path("recommendation").path("enum").toString())
                .contains("RESOLVED", "IGNORED", "KEEP_OPEN");
        assertThat(req.path("messages").get(0).path("role").asString()).isEqualTo("system");
        assertThat(req.path("messages").get(0).path("content").asString()).startsWith("시스템").contains("JSON 스키마");
        assertThat(req.path("messages").get(1).path("content").asString()).isEqualTo("사용자");
    }

    @Test
    @DisplayName("응답: content 의 JSON 을 record 로 읽는다. 중첩 record·목록·소문자 enum 도 받는다")
    void parsesNested() {
        reply("{\"groups\":[{\"groupKey\":\"MISSING_IN_A\",\"name\":\"결제 누락\",\"description\":\"설명\","
                + "\"recommendation\":\"keep_open\"}]}", "stop");

        GroupLabelResult r = client.ask("s", "u", GroupLabelResult.class);

        assertThat(r.groups()).hasSize(1);
        assertThat(r.groups().get(0).name()).isEqualTo("결제 누락");
        assertThat(r.groups().get(0).recommendation()).isEqualTo(AiRecommendation.KEEP_OPEN);
    }

    @Test
    @DisplayName("스키마를 어긴 응답(필드 누락, null, 없는 enum, JSON 아님)은 AiCallException")
    void rejectsInvalidContent() {
        for (String bad : List.of(
                "{\"cause\":\"원인\",\"evidence\":\"근거\",\"recommendation\":\"RESOLVED\"}",
                "{\"cause\":null,\"evidence\":\"근거\",\"recommendation\":\"RESOLVED\",\"confidence\":\"HIGH\"}",
                "{\"cause\":\"원인\",\"evidence\":\"근거\",\"recommendation\":\"DELETE\",\"confidence\":\"HIGH\"}",
                "죄송합니다", "")) {
            reply(bad, "stop");
            assertThatThrownBy(() -> client.ask("s", "u", MismatchAnalysisResult.class))
                    .as(bad).isInstanceOf(AiCallException.class);
        }
    }

    @Test
    @DisplayName("길이 제한으로 잘린 응답, HTTP 오류(없는 모델 등)는 AiCallException")
    void rejectsTruncatedAndHttpErrors() {
        reply("{\"cause\":\"원", "length");
        assertThatThrownBy(() -> client.ask("s", "u", MismatchAnalysisResult.class))
                .isInstanceOf(AiCallException.class).hasMessageContaining("잘렸");

        status = 404;
        responseBody = "{\"error\":\"model 'test-model' not found\"}";
        assertThatThrownBy(() -> client.ask("s", "u", MismatchAnalysisResult.class))
                .isInstanceOf(AiCallException.class).hasMessageContaining("404").hasMessageContaining("not found");
    }

    @Test
    @DisplayName("Ollama 서버가 없으면 AiCallException (연결 실패)")
    void serverDown() throws IOException {
        int freePort;
        try (ServerSocket s = new ServerSocket(0)) {
            freePort = s.getLocalPort();
        }
        OllamaAiClient down = new OllamaAiClient("http://127.0.0.1:" + freePort, "m", Duration.ofSeconds(2), 8192, 2048);
        assertThatThrownBy(() -> down.ask("s", "u", MismatchAnalysisResult.class))
                .isInstanceOf(AiCallException.class).hasMessageContaining("ollama serve");
    }

    @Test
    @DisplayName("JsonSchemas: 설명(description)과 required, additionalProperties=false 를 넣는다. record 가 아니면 거부")
    void schema() {
        Map<String, Object> s = JsonSchemas.of(GroupLabelResult.class);
        JsonNode node = JSON.valueToTree(s);
        JsonNode label = node.path("properties").path("groups").path("items");
        assertThat(node.path("additionalProperties").asBoolean()).isFalse();
        assertThat(label.path("required").toString()).contains("groupKey", "name", "description", "recommendation");
        assertThat(label.path("properties").path("name").path("description").asString()).contains("20자");
        assertThatThrownBy(() -> JsonSchemas.of(String.class)).isInstanceOf(IllegalArgumentException.class);
    }
}
