package com.example.recon.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** "오늘" 을 테스트에서 고정할 수 있도록 Clock 을 빈으로 둔다. (자연어 검색의 상대 날짜, #69) */
@Configuration
public class ClockConfig {

    @Bean
    Clock clock() {
        return Clock.systemDefaultZone();
    }
}
