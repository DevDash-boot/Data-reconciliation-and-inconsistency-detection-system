package com.example.recon.matching;

import java.time.LocalDateTime;

/**
 * 대조에 쓰는 가벼운 행. 결제(A)와 주문(B)을 같은 모양으로 맞춘다.
 *   A: key = merchant_uid, amount = amount,       status = status, occurredAt = paid_at
 *   B: key = order_no,     amount = total_amount, status = status, occurredAt = ordered_at
 * occurredAt 은 대조 기간(#77)을 거를 때만 쓴다.
 */
public record Row(String key, long amount, String status, LocalDateTime occurredAt) {

    public Row(String key, long amount, String status) {
        this(key, amount, status, null);
    }
}
