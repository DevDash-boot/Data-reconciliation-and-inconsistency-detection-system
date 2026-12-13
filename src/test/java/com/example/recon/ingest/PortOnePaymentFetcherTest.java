package com.example.recon.ingest;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.LocalDate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class PortOnePaymentFetcherTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 1);

    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://portone.test");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final PortOnePaymentFetcher fetcher = new PortOnePaymentFetcher(builder.build(), "test-secret", 0);

    private static String page(int total, int from, int to) {
        String items = IntStream.range(from, to).mapToObj(i -> """
                {"status":"PAID","id":"O-%d","transactionId":"tx-%04d","amount":{"total":100,"cancelled":0},
                 "paidAt":"2026-11-01T01:00:00Z","customer":{"name":"hidden"}}""".formatted(i, i))
                .collect(Collectors.joining(","));
        return "{\"items\":[" + items + "],\"page\":{\"totalCount\":" + total + "}}";
    }

    private void respond(String body) {
        server.expect(once(), method(HttpMethod.GET))
                .andExpect(header("Authorization", "PortOne test-secret"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
    }

    @Test
    @DisplayName("페이지를 모두 받아 표준 CSV 로 바꾼다 (서울 시각, 개인정보 제외)")
    void fetchesAllPages() {
        respond(page(101, 0, 100));
        respond(page(101, 100, 101));

        SourceFetcher.Fetched f = fetcher.fetch(DAY, DAY);

        assertThat(f.expectedRows()).isEqualTo(101);
        assertThat(f.csv().lines()).hasSize(102).contains("tx-0000,O-0,100,paid,2026-11-01T10:00:00,0");
        assertThat(f.csv()).doesNotContain("hidden");
        server.verify();
    }

    @Test
    @DisplayName("생성 시각 기준으로 거르고 요청 시각 오름차순으로 받는다")
    void filtersByCreatedAtInStableOrder() {
        server.expect(once(), method(HttpMethod.GET))
                .andExpect(request -> {
                    String query = java.net.URLDecoder.decode(request.getURI().getRawQuery(),
                            java.nio.charset.StandardCharsets.UTF_8);
                    assertThat(query).startsWith("requestBody=")
                            .contains("\"timestampType\":\"CREATED_AT\"", "\"sortBy\":\"REQUESTED_AT\"",
                                    "\"sortOrder\":\"ASC\"", "2026-11-01T00:00+09:00");
                })
                .andRespond(withSuccess(page(0, 0, 0), MediaType.APPLICATION_JSON));

        fetcher.fetch(DAY, DAY);
        server.verify();
    }

    @Test
    @DisplayName("중간 페이지가 계속 실패하면 아무것도 돌려주지 않는다")
    void failedPageFails() {
        respond(page(101, 0, 100));
        server.expect(times(4), method(HttpMethod.GET)).andRespond(withServerError());

        assertThatThrownBy(() -> fetcher.fetch(DAY, DAY)).isInstanceOf(IngestFailedException.class);
        server.verify();
    }

    @Test
    @DisplayName("받는 중에 건수가 바뀌면 처음부터 다시 받는다 (최대 2회)")
    void restartsWhenCountChanges() {
        for (int i = 0; i < 3; i++) {
            respond(page(101, 0, 100));
            respond(page(102, 100, 102));
        }

        assertThatThrownBy(() -> fetcher.fetch(DAY, DAY)).hasMessageContaining("계속 바뀝니다");
        server.verify();
    }
}
