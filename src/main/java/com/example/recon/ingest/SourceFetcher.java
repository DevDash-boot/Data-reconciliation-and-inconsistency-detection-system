package com.example.recon.ingest;

import com.example.recon.upload.UploadType;

import java.time.LocalDate;

/** 기간의 원천 데이터를 가져온다 (#85). 결과는 업로드와 같은 표준 CSV 라서 같은 검증·적재 경로를 탄다. */
public interface SourceFetcher {

    /**
     * @param expectedRows      원천이 말하는 건수. 없으면 null (검증 생략)
     * @param expectedAmountSum 원천이 말하는 금액 합계. 없으면 null
     */
    record Fetched(String fileName, String csv, Long expectedRows, Long expectedAmountSum) {
    }

    UploadType type();

    Fetched fetch(LocalDate from, LocalDate to);
}
