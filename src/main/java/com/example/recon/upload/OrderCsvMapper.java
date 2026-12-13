package com.example.recon.upload;

import java.io.Reader;
import java.util.List;
import java.util.Map;

public final class OrderCsvMapper {

    public static final List<String> HEADER = List.of("order_no", "total_amount", "status", "ordered_at");
    /** 없어도 되는 컬럼 (#78). 없거나 비어 있으면 0 */
    public static final List<String> OPTIONAL = List.of("refund_amount");

    private OrderCsvMapper() {
    }

    public static ParseResult<OrderRecord> parse(Reader reader) {
        return parse(reader, null);
    }

    /** mapping: 표준 컬럼 → 파일 컬럼 (#71). null 이면 헤더가 HEADER 와 같아야 한다 */
    public static ParseResult<OrderRecord> parse(Reader reader, Map<String, String> mapping) {
        return CsvTable.parse(reader, HEADER, OPTIONAL, mapping, (rowNo, c) -> {
            String orderNo = CsvTable.required(c.get(0), "order_no", 100);
            long totalAmount = CsvTable.parseAmount(c.get(1), "total_amount");
            return new OrderRecord(orderNo, totalAmount,
                    CsvTable.required(c.get(2), "status", 20),
                    CsvTable.parseDateTime(c.get(3), "ordered_at"),
                    rowNo,
                    CsvTable.parseDeduction(c.get(4), "refund_amount", totalAmount));
        });
    }
}
