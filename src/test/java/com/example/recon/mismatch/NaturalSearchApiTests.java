package com.example.recon.mismatch;

import com.example.recon.ai.AiClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 자연어 검색 API 와 목록 화면 (#69) */
@SpringBootTest
@ActiveProfiles("test")
class NaturalSearchApiTests {

    @MockitoBean AiClient aiClient;
    @Autowired WebApplicationContext context;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        when(aiClient.isEnabled()).thenReturn(true);
        when(aiClient.ask(anyString(), anyString(), eq(SearchIntent.class)))
                .thenReturn(new SearchIntent("3", "MISSING_IN_B", "", "", "", "", ""));
    }

    @Test
    @DisplayName("USER 도 변환 API 를 쓸 수 있고, 비로그인은 401")
    void api() throws Exception {
        mvc.perform(get("/api/mismatches/ai-search").param("q", "3번 Job 주문 없는 결제").with(user("u").roles("USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value("3"))
                .andExpect(jsonPath("$.type").value("MISSING_IN_B"))
                .andExpect(jsonPath("$.searchUrl").value("/mismatches?size=20&jobId=3&type=MISSING_IN_B"));
        mvc.perform(get("/api/mismatches/ai-search").param("q", "x")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/mismatches/ai-search").with(user("u").roles("USER"))).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("켜져 있으면 목록 화면에 입력창이 보이고, 꺼져 있으면 숨기며 503")
    void page() throws Exception {
        String on = mvc.perform(get("/mismatches").with(user("u").roles("USER")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(on).contains("id=\"ai-query\"");

        when(aiClient.isEnabled()).thenReturn(false);
        String off = mvc.perform(get("/mismatches").with(user("u").roles("USER")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(off).doesNotContain("id=\"ai-query\"").contains("id=\"filter-form\"");
        mvc.perform(get("/api/mismatches/ai-search").param("q", "x").with(user("u").roles("USER")))
                .andExpect(status().isServiceUnavailable());
    }
}
