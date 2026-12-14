package com.example.recon.upload;

import com.example.recon.ai.AiClient;
import com.example.recon.ai.AiUnavailableException;
import com.example.recon.support.TestCsv;
import com.example.recon.support.TestDb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** CSV 컬럼 매핑 제안과 매핑 업로드 (#71). AiClient 는 mock. */
@SpringBootTest
@ActiveProfiles("test")
class CsvMappingTests {

    /** PG 사 원본처럼 이름·순서가 다른 결제 CSV */
    private static final String PG_CSV = """
            결제일시,주문번호,거래ID,금액,상태,메모
            2026-11-01T10:00:00,O-1,imp_1,100,paid,첫 주문
            2026-11-01T11:00:00,O-2,imp_2,200,paid,
            """;

    private static final Map<String, String> PG_MAPPING = ordered(
            "payment_id", "거래ID", "merchant_uid", "주문번호", "amount", "금액", "status", "상태", "paid_at", "결제일시");

    @MockitoBean AiClient aiClient;
    @Autowired CsvMappingService mappingService;
    @Autowired UploadService uploadService;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        TestDb.clean(jdbc);
        // 화면 로그인 요청처럼 CSRF 토큰을 붙인다 (#116)
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
                .defaultRequest(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .build();
    }

    // ---- ColumnMapping ----

    @Test
    @DisplayName("ColumnMapping: 올바른 매핑은 문제가 없다")
    void validMapping() {
        List<String> header = List.of("결제일시", "주문번호", "거래ID", "금액", "상태", "메모");
        assertThat(ColumnMapping.problems(PaymentCsvMapper.HEADER, header, PG_MAPPING)).isEmpty();
        assertThat(ColumnMapping.resolve(PaymentCsvMapper.HEADER, header, PG_MAPPING)).containsExactly(2, 1, 3, 4, 0);
    }

    @Test
    @DisplayName("ColumnMapping: 빠진 필수 컬럼, 없는 파일 컬럼, 두 번 쓴 컬럼, 모르는 표준 컬럼, 중복 헤더를 잡는다")
    void invalidMappings() {
        List<String> header = List.of("a", "b", "c", "d", "d");
        Map<String, String> mapping = ordered(
                "payment_id", "a", "merchant_uid", "a", "amount", "없음", "status", "d", "extra", "b");
        List<String> problems = ColumnMapping.problems(PaymentCsvMapper.HEADER, header, mapping);
        assertThat(problems).anyMatch(p -> p.contains("알 수 없는 표준 컬럼") && p.contains("extra"));
        assertThat(problems).anyMatch(p -> p.contains("빠진 필수 컬럼") && p.contains("paid_at"));
        assertThat(problems).anyMatch(p -> p.contains("파일에 없는 컬럼") && p.contains("없음"));
        assertThat(problems).anyMatch(p -> p.contains("두 번") && p.contains("a"));
        assertThat(problems).anyMatch(p -> p.contains("여러 개") && p.contains("d"));
        assertThatThrownBy(() -> ColumnMapping.resolve(PaymentCsvMapper.HEADER, header, mapping))
                .isInstanceOf(InvalidCsvException.class);
    }

    // ---- 매핑 제안 ----

    @Test
    @DisplayName("헤더가 표준이면 AI 를 부르지 않고 그대로 쓴다 (꺼져 있어도 된다)")
    void standardHeaderSkipsAi() {
        CsvMappingSuggestion s = mappingService.suggest(UploadType.PAYMENT,
                TestCsv.stream(TestCsv.payments("imp_1,O-1,100,paid,2026-11-01T10:00:00")));

        assertThat(s.standard()).isTrue();
        assertThat(s.aiUsed()).isFalse();
        assertThat(s.missing()).isEmpty();
        assertThat(s.mapping()).containsEntry("merchant_uid", "merchant_uid");
        verify(aiClient, never()).ask(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("헤더가 다르면 헤더와 샘플 행을 AI 에 보내고, 받은 매핑을 표준 순서로 정리한다")
    void suggestsMappingWithAi() {
        when(aiClient.isEnabled()).thenReturn(true);
        when(aiClient.ask(anyString(), anyString(), eq(CsvMappingResult.class))).thenReturn(new CsvMappingResult(List.of(
                new CsvMappingResult.Match("paid_at", "결제일시"),
                new CsvMappingResult.Match("merchant_uid", "주문번호"),
                new CsvMappingResult.Match("payment_id", "거래ID"),
                new CsvMappingResult.Match("amount", "금액"),
                new CsvMappingResult.Match("status", "상태")), ""));

        CsvMappingSuggestion s = mappingService.suggest(UploadType.PAYMENT, stream(PG_CSV));

        assertThat(s.standard()).isFalse();
        assertThat(s.aiUsed()).isTrue();
        assertThat(s.mapping()).containsExactlyEntriesOf(PG_MAPPING);
        assertThat(s.missing()).isEmpty();
        assertThat(s.warnings()).isEmpty();
        assertThat(s.fileHeader()).containsExactly("결제일시", "주문번호", "거래ID", "금액", "상태", "메모");
        verify(aiClient).ask(anyString(), org.mockito.ArgumentMatchers.contains("O-1"), eq(CsvMappingResult.class));
    }

    @Test
    @DisplayName("AI 제안 검증: 파일에 없는 컬럼·두 번 쓴 컬럼·모르는 표준 컬럼은 버리고 빠진 컬럼으로 알린다")
    void validateDropsBadSuggestions() {
        List<String> header = List.of("결제일시", "주문번호", "거래ID", "금액", "상태");
        CsvMappingSuggestion s = CsvMappingService.validate(UploadType.PAYMENT, PaymentCsvMapper.HEADER, header,
                new CsvMappingResult(List.of(
                        new CsvMappingResult.Match("payment_id", "거래ID"),
                        new CsvMappingResult.Match("merchant_uid", "주문번호"),
                        new CsvMappingResult.Match("amount", "주문번호"),       // 두 번 씀
                        new CsvMappingResult.Match("status", "결제상태"),       // 파일에 없음
                        new CsvMappingResult.Match("refund", "금액"),          // 모르는 표준 컬럼
                        new CsvMappingResult.Match("paid_at", "")),            // 대응 없음
                        "금액에 쉼표가 있을 수 있습니다"));

        assertThat(s.mapping()).containsExactlyEntriesOf(ordered("payment_id", "거래ID", "merchant_uid", "주문번호"));
        assertThat(s.missing()).containsExactly("amount", "status", "paid_at");
        assertThat(s.warnings()).hasSize(3).last().isEqualTo("금액에 쉼표가 있을 수 있습니다");
    }

    @Test
    @DisplayName("헤더가 다른데 AI 가 꺼져 있으면 AiUnavailableException")
    void disabled() {
        assertThatThrownBy(() -> mappingService.suggest(UploadType.PAYMENT, stream(PG_CSV)))
                .isInstanceOf(AiUnavailableException.class);
    }

    // ---- 매핑 업로드 ----

    @Test
    @DisplayName("확인한 매핑으로 업로드하면 기존 행 검증을 거쳐 적재된다")
    void uploadWithMapping() {
        UploadResult r = uploadService.upload(UploadType.PAYMENT, "pg.csv", stream(PG_CSV), PG_MAPPING);

        assertThat(r.totalRows()).isEqualTo(2);
        assertThat(r.validRows()).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "select payment_id from source_payment where merchant_uid = 'O-2'", String.class)).isEqualTo("imp_2");
    }

    @Test
    @DisplayName("매핑 없이 표준이 아닌 헤더를 올리면 기존처럼 거부된다")
    void uploadWithoutMappingStillStrict() {
        assertThatThrownBy(() -> uploadService.upload(UploadType.PAYMENT, "pg.csv", stream(PG_CSV)))
                .isInstanceOf(InvalidCsvException.class);
    }

    // ---- API ----

    @Test
    @DisplayName("API: 매핑 업로드 201, 잘못된 매핑·JSON 은 400")
    void uploadApi() throws Exception {
        mvc.perform(multipart("/api/uploads").file(file(PG_CSV)).param("type", "PAYMENT")
                        .param("mapping", "{\"payment_id\":\"거래ID\",\"merchant_uid\":\"주문번호\",\"amount\":\"금액\","
                                + "\"status\":\"상태\",\"paid_at\":\"결제일시\"}")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.validRows").value(2));
        mvc.perform(multipart("/api/uploads").file(file(PG_CSV)).param("type", "PAYMENT")
                        .param("mapping", "{\"payment_id\":\"거래ID\"}")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/uploads").file(file(PG_CSV)).param("type", "PAYMENT")
                        .param("mapping", "not-json")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("API: 매핑 제안은 ADMIN 만, USER 는 403, 꺼져 있으면 503")
    void suggestionApi() throws Exception {
        mvc.perform(multipart("/api/uploads/mapping-suggestion").file(file(PG_CSV)).param("type", "PAYMENT")
                        .with(user("u").roles("USER")))
                .andExpect(status().isForbidden());
        mvc.perform(multipart("/api/uploads/mapping-suggestion").file(file(PG_CSV)).param("type", "PAYMENT")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AI_DISABLED"));
        mvc.perform(multipart("/api/uploads/mapping-suggestion")
                        .file(file(TestCsv.payments("imp_1,O-1,100,paid,2026-11-01T10:00:00"))).param("type", "PAYMENT")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.standard").value(true))
                .andExpect(jsonPath("$.aiUsed").value(false));
    }

    private static MockMultipartFile file(String csv) {
        return new MockMultipartFile("file", "pg.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
    }

    private static java.io.InputStream stream(String csv) {
        return TestCsv.stream(csv);
    }

    private static Map<String, String> ordered(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }
}
