package com.example.recon.mismatch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 규칙 그룹 키 (#70). AI 없이 같은 입력이면 같은 키. */
class MismatchGroupKeyTests {

    private static String key(MismatchType type, String diff) {
        return MismatchGroupKey.of(type, diff).key();
    }

    @Test
    @DisplayName("누락 유형은 유형 하나가 한 그룹")
    void missing() {
        assertThat(key(MismatchType.MISSING_IN_A, "{\"presentIn\":\"B\"}")).isEqualTo("MISSING_IN_A");
        assertThat(key(MismatchType.MISSING_IN_B, null)).isEqualTo("MISSING_IN_B");
    }

    @Test
    @DisplayName("중복은 어느 쪽에 중복이 있는지로 나눈다")
    void duplicate() {
        assertThat(key(MismatchType.DUPLICATE, "{\"countA\":2,\"countB\":1}")).isEqualTo("DUPLICATE:A");
        assertThat(key(MismatchType.DUPLICATE, "{\"countA\":1,\"countB\":3}")).isEqualTo("DUPLICATE:B");
        assertThat(key(MismatchType.DUPLICATE, "{\"countA\":2,\"countB\":2}")).isEqualTo("DUPLICATE:AB");
        assertThat(key(MismatchType.DUPLICATE, "깨진 값")).isEqualTo("DUPLICATE:?");
    }

    @Test
    @DisplayName("값 차이: 금액 방향, 상태 값 쌍, 필드 조합(이름순)으로 나눈다")
    void valueDiff() {
        assertThat(key(MismatchType.VALUE_DIFF, "{\"amount\":{\"a\":\"50000\",\"b\":\"45000\"}}"))
                .isEqualTo("VALUE_DIFF:amount(a>b)");
        assertThat(key(MismatchType.VALUE_DIFF, "{\"amount\":{\"a\":\"100\",\"b\":\"200\"}}"))
                .isEqualTo("VALUE_DIFF:amount(a<b)");
        assertThat(key(MismatchType.VALUE_DIFF, "{\"status\":{\"a\":\"cancelled\",\"b\":\"PAID\"}}"))
                .isEqualTo("VALUE_DIFF:status(CANCELLED/PAID)");
        assertThat(key(MismatchType.VALUE_DIFF,
                "{\"status\":{\"a\":\"CANCELLED\",\"b\":\"PAID\"},\"amount\":{\"a\":\"1\",\"b\":\"2\"}}"))
                .isEqualTo("VALUE_DIFF:amount(a<b)+status(CANCELLED/PAID)");
        assertThat(key(MismatchType.VALUE_DIFF, "{\"amount\":{\"a\":\"x\",\"b\":\"2\"}}"))
                .isEqualTo("VALUE_DIFF:amount(?)");
        assertThat(key(MismatchType.VALUE_DIFF, "")).isEqualTo("VALUE_DIFF:?");
    }

    @Test
    @DisplayName("라벨은 사람이 읽을 수 있는 한국어")
    void label() {
        assertThat(MismatchGroupKey.of(MismatchType.VALUE_DIFF, "{\"amount\":{\"a\":\"5\",\"b\":\"4\"}}").label())
                .isEqualTo("금액 차이 (결제가 큼)");
    }
}
