package com.example.recon.mismatch;

import com.example.recon.ai.AiClient;
import com.example.recon.ai.AiUnavailableException;
import com.example.recon.common.exception.BadRequestException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 자연어 검색 변환과 서버 측 재검증 (#69). 스프링 없이 AiClient mock 과 고정 시계로 돈다. */
class NaturalSearchServiceTests {

    private static final Clock TODAY = Clock.fixed(Instant.parse("2026-12-04T01:00:00Z"), ZoneId.of("Asia/Seoul"));

    private AiClient ai;
    private NaturalSearchService service;

    @BeforeEach
    void setUp() {
        ai = mock(AiClient.class);
        when(ai.isEnabled()).thenReturn(true);
        service = new NaturalSearchService(ai, TODAY);
    }

    private void aiReturns(SearchIntent intent) {
        when(ai.ask(anyString(), anyString(), eq(SearchIntent.class))).thenReturn(intent);
    }

    @Test
    @DisplayName("정상 변환: 값이 그대로 필터가 되고, 오늘 날짜를 프롬프트로 넘긴다")
    void validIntent() {
        aiReturns(new SearchIntent("", "VALUE_DIFF", "OPEN", "", "2026-11-23", "2026-11-29", ""));

        NaturalSearchResponse r = service.interpret("지난주 금액 다른 것 중 아직 처리 안 한 것");

        assertThat(r.type()).isEqualTo("VALUE_DIFF");
        assertThat(r.status()).isEqualTo("OPEN");
        assertThat(r.from()).isEqualTo("2026-11-23");
        assertThat(r.to()).isEqualTo("2026-11-29");
        assertThat(r.warnings()).isEmpty();
        assertThat(r.searchUrl()).isEqualTo("/mismatches?size=20&type=VALUE_DIFF&status=OPEN&from=2026-11-23&to=2026-11-29");

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(ai).ask(anyString(), prompt.capture(), eq(SearchIntent.class));
        assertThat(prompt.getValue()).contains("<today>2026-12-04 (FRIDAY)</today>", "<query>지난주");
    }

    @Test
    @DisplayName("소문자 enum 은 받아 주고, 없는 enum 값은 버리고 경고한다")
    void enumValidation() {
        aiReturns(new SearchIntent("", "value_diff", "CLOSED", "", "", "", ""));

        NaturalSearchResponse r = service.interpret("닫힌 금액 차이");

        assertThat(r.type()).isEqualTo("VALUE_DIFF");
        assertThat(r.status()).isEmpty();
        assertThat(r.warnings()).containsExactly("상태 값이 올바르지 않아 뺐습니다: CLOSED");
    }

    @Test
    @DisplayName("뒤집힌 기간은 기간 조건을 통째로 빼고, 형식이 틀린 날짜도 뺀다")
    void dateValidation() {
        aiReturns(new SearchIntent("", "", "", "", "2026-12-01", "2026-11-01", ""));
        NaturalSearchResponse reversed = service.interpret("이상한 기간");
        assertThat(reversed.from()).isEmpty();
        assertThat(reversed.to()).isEmpty();
        assertThat(reversed.warnings()).hasSize(1).first().asString().contains("기간이 뒤집혀");

        aiReturns(new SearchIntent("", "", "", "", "지난주", "2026-11-30", ""));
        NaturalSearchResponse badFormat = service.interpret("지난주");
        assertThat(badFormat.from()).isEmpty();
        assertThat(badFormat.to()).isEqualTo("2026-11-30");
        assertThat(badFormat.warnings()).containsExactly("시작일 형식이 올바르지 않아 뺐습니다: 지난주");
    }

    @Test
    @DisplayName("숫자가 아닌 Job 번호는 버리고, 표현 못 한 요청과 함께 경고한다. 키워드는 URL 인코딩")
    void jobIdAndUnsupported() {
        aiReturns(new SearchIntent("일번", "", "", "O-00 1", "", "", "금액 10만원 이상 조건은 지원하지 않습니다"));

        NaturalSearchResponse r = service.interpret("1번 Job 에서 10만원 이상");

        assertThat(r.jobId()).isEmpty();
        assertThat(r.keyword()).isEqualTo("O-00 1");
        assertThat(r.searchUrl()).isEqualTo("/mismatches?size=20&keyword=O-00+1");
        assertThat(r.warnings()).containsExactly(
                "Job 번호를 알아보지 못해 뺐습니다: 일번",
                "필터로 바꾸지 못한 부분: 금액 10만원 이상 조건은 지원하지 않습니다");
    }

    @Test
    @DisplayName("빈 문장, 너무 긴 문장은 AI 를 부르지 않고 400. 꺼져 있으면 AiUnavailableException")
    void rejectsBeforeCallingAi() {
        assertThatThrownBy(() -> service.interpret("  ")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.interpret("가".repeat(NaturalSearchService.MAX_QUERY + 1)))
                .isInstanceOf(BadRequestException.class);
        when(ai.isEnabled()).thenReturn(false);
        assertThatThrownBy(() -> service.interpret("열린 것")).isInstanceOf(AiUnavailableException.class);
        verify(ai, never()).ask(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("AI 가 null 을 줘도 조건 없음으로 처리한다")
    void nullsAreEmpty() {
        aiReturns(new SearchIntent(null, null, null, null, null, null, null));

        NaturalSearchResponse r = service.interpret("전부");

        assertThat(r.searchUrl()).isEqualTo("/mismatches?size=20");
        assertThat(r.warnings()).isEmpty();
    }
}
