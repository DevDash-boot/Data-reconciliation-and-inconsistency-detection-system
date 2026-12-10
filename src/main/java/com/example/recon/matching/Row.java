package com.example.recon.matching;

/**
 * 대조에 쓰는 가벼운 행. 결제(A)와 주문(B)을 같은 모양으로 맞춘다.
 *   A: key = merchant_uid, amount = amount,       status = status, cancelAmount = cancel_amount
 *   B: key = order_no,     amount = total_amount, status = status, cancelAmount = refund_amount
 * amount 는 원 금액이다. 순액이 필요한 전략(NET)만 netAmount() 를 쓴다.
 */
public record Row(String key, long amount, String status, long cancelAmount) {

    public Row(String key, long amount, String status) {
        this(key, amount, status, 0);
    }

    public long netAmount() {
        return amount - cancelAmount;
    }
}
