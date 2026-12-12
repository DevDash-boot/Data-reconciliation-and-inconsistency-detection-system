package com.example.recon.matching;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GraceWindowTest {

    private static final LocalDate DAY1 = LocalDate.of(2026, 3, 1);
    private static final LocalDate DAY2 = DAY1.plusDays(1);

    private static ReconciliationResult run(LocalDate day, int grace, List<Row> a, List<Row> b) {
        GraceWindow window = new GraceWindow(new Period(day, day), grace);
        GraceWindow.Scoped s = window.apply(a, b);
        return window.mark(new ReconciliationEngine().reconcile(s.a().rows(), s.b().rows()), s);
    }

    private static Row row(String key, String status, LocalDateTime at) {
        return new Row(key, 100, status, at);
    }

    @Test
    @DisplayName("자정을 넘는 정상 거래는 두 날짜 어디에도 불일치가 아니다")
    void crossMidnightPairIsMatchedOnce() {
        List<Row> a = List.of(row("O-1", "paid", DAY2.atTime(0, 1)));
        List<Row> b = List.of(row("O-1", "PAID", DAY1.atTime(23, 59)));

        assertThat(run(DAY1, 30, a, b).items()).isEmpty();
        assertThat(run(DAY2, 30, a, b).items()).isEmpty();
        // 유예가 없으면 두 번 잡힌다
        assertThat(run(DAY1, 0, a, b).items()).hasSize(1);
        assertThat(run(DAY2, 0, a, b).items()).hasSize(1);
    }

    @Test
    @DisplayName("키 해시로 나눠 대조해도 결과가 같다 (IN_MEMORY = CHUNKED)")
    void partitionedEqualsWhole() {
        List<Row> a = new java.util.ArrayList<>();
        List<Row> b = new java.util.ArrayList<>();
        for (int i = 0; i < 300; i++) {
            LocalDateTime at = DAY1.atTime(23, 0).plusMinutes(i % 120);
            if (i % 7 != 0) {
                a.add(row("O-" + i, "paid", at));
            }
            if (i % 11 != 0) {
                b.add(row("O-" + i, "PAID", at.minusMinutes(i % 3)));
            }
        }
        List<MismatchItem> parts = new java.util.ArrayList<>();
        for (int p = 0; p < 8; p++) {
            int partition = p;
            parts.addAll(run(DAY1, 30,
                    a.stream().filter(r -> HashPartitioner.partition(r.key(), 8) == partition).toList(),
                    b.stream().filter(r -> HashPartitioner.partition(r.key(), 8) == partition).toList()).items());
        }
        assertThat(parts).containsExactlyInAnyOrderElementsOf(run(DAY1, 30, a, b).items());
    }

    @Test
    @DisplayName("기간 끝의 짝 없는 건은 보류, 그보다 이른 건은 확정이며 한 날짜에만 보고된다")
    void lateSingleRowIsTentative() {
        List<Row> a = List.of(row("O-late", "paid", DAY1.atTime(23, 50)), row("O-early", "paid", DAY1.atTime(12, 0)));

        assertThat(run(DAY1, 30, a, List.of()).items())
                .extracting(MismatchItem::key, MismatchItem::tentativeReason)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("O-late", "CUTOFF"),
                        org.assertj.core.groups.Tuple.tuple("O-early", null));
        assertThat(run(DAY2, 30, a, List.of()).items()).isEmpty();
    }
}
