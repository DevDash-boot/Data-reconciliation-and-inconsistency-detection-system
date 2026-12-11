package com.example.recon.upload;

import java.time.LocalDateTime;

public record OrderRecord(String orderNo, long totalAmount, String status,
                          LocalDateTime orderedAt, int rowNo, long refundAmount) {

    public OrderRecord(String orderNo, long totalAmount, String status, LocalDateTime orderedAt, int rowNo) {
        this(orderNo, totalAmount, status, orderedAt, rowNo, 0);
    }
}
