package com.example.recon.matching;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 대조 기간 (#77). 양 끝 날짜를 포함한다: [from 00:00:00, to+1일 00:00:00).
 * 원천 파일의 시각은 Asia/Seoul 기준의 지역 시각이므로 시간대 변환 없이 비교한다.
 */
public record Period(LocalDate from, LocalDate to) {

    /** 기간 안의 행과 기간 밖 행 수 */
    public record Filtered(List<Row> rows, int outOfPeriod) {
    }

    public boolean contains(LocalDateTime time) {
        return !time.isBefore(from.atStartOfDay()) && time.isBefore(to.plusDays(1).atStartOfDay());
    }

    public Filtered filter(List<Row> raw) {
        List<Row> rows = new ArrayList<>(raw.size());
        for (Row r : raw) {
            if (contains(r.occurredAt())) {
                rows.add(r);
            }
        }
        return new Filtered(rows, raw.size() - rows.size());
    }

    @Override
    public String toString() {
        return from + "~" + to;
    }
}
