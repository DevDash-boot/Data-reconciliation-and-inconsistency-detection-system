package com.example.recon.matching;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PeriodTest {

    private final Period period = new Period(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 2));

    @Test
    @DisplayName("from 00:00:00 은 포함, to 다음날 00:00:00 은 제외한다")
    void boundaries() {
        assertThat(period.contains(LocalDateTime.of(2026, 2, 28, 23, 59, 59))).isFalse();
        assertThat(period.contains(LocalDateTime.of(2026, 3, 1, 0, 0, 0))).isTrue();
        assertThat(period.contains(LocalDateTime.of(2026, 3, 2, 23, 59, 59, 999_999_000))).isTrue();
        assertThat(period.contains(LocalDateTime.of(2026, 3, 3, 0, 0, 0))).isFalse();
    }

    @Test
    @DisplayName("기간 밖 행은 빼고 개수를 센다")
    void filter() {
        Period.Filtered f = period.filter(List.of(
                new Row("O-1", 1, "PAID", LocalDateTime.of(2026, 3, 1, 12, 0)),
                new Row("O-2", 1, "PAID", LocalDateTime.of(2026, 3, 5, 12, 0))));

        assertThat(f.rows()).extracting(Row::key).containsExactly("O-1");
        assertThat(f.outOfPeriod()).isEqualTo(1);
    }
}
