package com.example.recon.upload;

import java.io.Reader;
import java.util.List;
import java.util.Map;

public final class PaymentCsvMapper {

    public static final List<String> HEADER = List.of("payment_id", "merchant_uid", "amount", "status", "paid_at");
    /** 없어도 되는 컬럼 (#78). 없거나 비어 있으면 0 */
    public static final List<String> OPTIONAL = List.of("cancel_amount");

    private PaymentCsvMapper() {
    }

    public static ParseResult<PaymentRecord> parse(Reader reader) {
        return parse(reader, null);
    }

    /** mapping: 표준 컬럼 → 파일 컬럼 (#71). null 이면 헤더가 HEADER 와 같아야 한다 */
    public static ParseResult<PaymentRecord> parse(Reader reader, Map<String, String> mapping) {
        return CsvTable.parse(reader, HEADER, OPTIONAL, mapping, (rowNo, c) -> {
            String paymentId = CsvTable.required(c.get(0), "payment_id", 100);
            String merchantUid = CsvTable.required(c.get(1), "merchant_uid", 100);
            long amount = CsvTable.parseAmount(c.get(2), "amount");
            return new PaymentRecord(paymentId, merchantUid, amount,
                    CsvTable.required(c.get(3), "status", 20),
                    CsvTable.parseDateTime(c.get(4), "paid_at"),
                    rowNo,
                    CsvTable.parseDeduction(c.get(5), "cancel_amount", amount));
        });
    }
}
