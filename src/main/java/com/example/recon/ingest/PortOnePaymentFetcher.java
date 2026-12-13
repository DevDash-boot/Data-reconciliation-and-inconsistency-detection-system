package com.example.recon.ingest;

import com.example.recon.upload.UploadType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * PortOne V2 결제 목록(GET /payments)을 기간 필터 + 페이지 반복으로 가져온다. (#85)
 * 우리 CSV 의 merchant_uid 는 PortOne 의 결제 id(가맹점이 정한 값), payment_id 는 transactionId 다.
 * 개인정보 항목은 읽지 않는다. 키와 요청 헤더는 로그에 남기지 않는다.
 */
@Component
@Slf4j
public class PortOnePaymentFetcher implements SourceFetcher {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final int PAGE_SIZE = 100;
    private static final int RETRIES = 3;
    private static final int RESTARTS = 2;

    private final RestClient client;
    private final String secret;
    private final long backoffMillis;

    @Autowired
    public PortOnePaymentFetcher(@Value("${recon.ingest.portone.base-url:https://api.portone.io}") String baseUrl,
                                 @Value("${recon.ingest.portone.api-secret:}") String secret) {
        this(RestClient.builder().baseUrl(baseUrl).build(), secret, 1000);
    }

    PortOnePaymentFetcher(RestClient client, String secret, long backoffMillis) {
        this.client = client;
        this.secret = secret;
        this.backoffMillis = backoffMillis;
    }

    @Override
    public UploadType type() {
        return UploadType.PAYMENT;
    }

    @Override
    public Fetched fetch(LocalDate from, LocalDate to) {
        if (secret.isBlank()) {
            throw new IngestFailedException("PORTONE_API_SECRET 이 설정되지 않았습니다");
        }
        for (int attempt = 0; attempt <= RESTARTS; attempt++) {
            Fetched fetched = fetchAll(from, to);
            if (fetched != null) {
                return fetched;
            }
            log.warn("수집 중 원천 건수가 바뀌었습니다 (시도 {}/{})", attempt + 1, RESTARTS + 1);
        }
        throw new IngestFailedException("수집 중 원천 건수가 계속 바뀝니다. 잠시 후 다시 시도하세요");
    }

    /** 페이지를 넘기는 중에 전체 건수가 바뀌면 null */
    private Fetched fetchAll(LocalDate from, LocalDate to) {
        // 순서를 고정해 같은 내용이면 같은 해시가 되게 한다
        Map<String, String> lines = new TreeMap<>();
        Long total = null;
        for (int page = 0; ; page++) {
            JsonNode body = request(from, to, page);
            JsonNode items = body.path("items");
            JsonNode count = body.path("page").path("totalCount");
            if (!count.isMissingNode() && !count.isNull()) {
                if (total != null && total != count.asLong()) {
                    return null;
                }
                total = count.asLong();
            }
            for (JsonNode item : items) {
                lines.put(item.path("transactionId").asString("") + "|" + item.path("id").asString(""), line(item));
            }
            if (items.size() < PAGE_SIZE) {
                break;
            }
        }
        List<String> out = new ArrayList<>();
        out.add("payment_id,merchant_uid,amount,status,paid_at,cancel_amount");
        out.addAll(lines.values());
        return new Fetched("portone_" + from + "_" + to + ".csv", String.join("\n", out) + "\n", total, null);
    }

    private JsonNode request(LocalDate from, LocalDate to, int page) {
        ObjectNode query = JSON.createObjectNode();
        query.putObject("page").put("number", page).put("size", PAGE_SIZE);
        // 기본값(STATUS_CHANGED_AT)은 나중에 취소되면 그 결제가 다른 날짜로 옮겨 간다. 생성 시각은 바뀌지 않는다
        query.putObject("filter")
                .put("timestampType", "CREATED_AT")
                .put("sortBy", "REQUESTED_AT")
                .put("sortOrder", "ASC")
                .put("from", from.atStartOfDay(SEOUL).toOffsetDateTime().toString())
                .put("until", to.plusDays(1).atStartOfDay(SEOUL).minusNanos(1000).toOffsetDateTime().toString());
        String json = JSON.writeValueAsString(query);
        for (int retry = 0; ; retry++) {
            try {
                String response = client.get()
                        .uri(b -> b.path("/payments").queryParam("requestBody", "{body}").build(json))
                        .header("Authorization", "PortOne " + secret)
                        .retrieve()
                        .body(String.class);
                return JSON.readTree(response);
            } catch (RestClientException e) {
                if (retry >= RETRIES) {
                    log.warn("PortOne 호출 실패 (page={}): {}", page, e.getClass().getSimpleName());
                    throw new IngestFailedException("PortOne 호출에 실패했습니다 (" + (RETRIES + 1) + "회 시도)");
                }
                sleep(backoffMillis << retry);
            }
        }
    }

    private static String line(JsonNode item) {
        String time = item.path("paidAt").asString("");
        if (time.isEmpty()) {
            time = item.path("requestedAt").asString("");
        }
        LocalDateTime at = time.isEmpty() ? null
                : OffsetDateTime.parse(time).atZoneSameInstant(SEOUL).toLocalDateTime();
        return String.join(",",
                csv(item.path("transactionId").asString(item.path("id").asString(""))),
                csv(item.path("id").asString("")),
                item.path("amount").path("total").asString(""),
                status(item.path("status").asString("")),
                at == null ? "" : TS.format(at),
                item.path("amount").path("cancelled").asString("0"));
    }

    private static String status(String portOne) {
        return switch (portOne) {
            case "PAID" -> "paid";
            case "CANCELLED" -> "cancelled";
            case "PARTIAL_CANCELLED" -> "partial_cancelled";
            case "FAILED" -> "failed";
            default -> "ready";
        };
    }

    private static String csv(String v) {
        return v.matches("[^,\"\r\n]*") ? v : "\"" + v.replace("\"", "\"\"") + "\"";
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IngestFailedException("수집이 중단되었습니다");
        }
    }
}
