package com.example.recon.upload;

import java.time.LocalDate;

/** 수집(#85)으로 만든 배치의 출처 정보. verified=false 는 통제 값 없이 적재했다는 뜻이다. */
public record IngestMeta(LocalDate periodFrom, LocalDate periodTo, Long expectedRows, Long expectedAmountSum,
                         boolean verified) {
}
