package com.example.recon.ingest;

import com.example.recon.upload.IngestMeta;
import com.example.recon.upload.OrderCsvMapper;
import com.example.recon.upload.OrderRecord;
import com.example.recon.upload.ParseResult;
import com.example.recon.upload.PaymentCsvMapper;
import com.example.recon.upload.PaymentRecord;
import com.example.recon.upload.UploadResult;
import com.example.recon.upload.UploadService;
import com.example.recon.upload.UploadType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

/** 수집 → 완전성 검증 → 적재 (#85). 검증에 실패하면 배치를 만들지 않는다. */
@Service
@Slf4j
public class IngestService {

    private final List<SourceFetcher> fetchers;
    private final UploadService uploadService;

    public IngestService(List<SourceFetcher> fetchers, UploadService uploadService) {
        this.fetchers = fetchers;
        this.uploadService = uploadService;
    }

    public UploadResult ingest(UploadType type, LocalDate from, LocalDate to) {
        try {
            return collect(type, from, to);
        } catch (IngestFailedException e) {
            log.warn("수집 실패 type={} {}~{}: {}", type, from, to, e.getMessage());
            throw e;
        }
    }

    private UploadResult collect(UploadType type, LocalDate from, LocalDate to) {
        SourceFetcher fetcher = fetchers.stream().filter(f -> f.type() == type).findFirst()
                .orElseThrow(() -> new IngestFailedException(type + " 수집 구현이 없습니다"));
        SourceFetcher.Fetched f = fetcher.fetch(from, to);
        verify(type, f);
        boolean verified = f.expectedRows() != null || f.expectedAmountSum() != null;
        return uploadService.ingest(type, f.fileName(),
                new ByteArrayInputStream(f.csv().getBytes(StandardCharsets.UTF_8)),
                new IngestMeta(from, to, f.expectedRows(), f.expectedAmountSum(), verified));
    }

    private void verify(UploadType type, SourceFetcher.Fetched f) {
        if (f.expectedRows() == null && f.expectedAmountSum() == null) {
            return;
        }
        long rows;
        long sum;
        if (type == UploadType.PAYMENT) {
            ParseResult<PaymentRecord> r = PaymentCsvMapper.parse(new StringReader(f.csv()));
            rows = r.validRows();
            sum = r.valid().stream().mapToLong(PaymentRecord::amount).sum();
        } else {
            ParseResult<OrderRecord> r = OrderCsvMapper.parse(new StringReader(f.csv()));
            rows = r.validRows();
            sum = r.valid().stream().mapToLong(OrderRecord::totalAmount).sum();
        }
        if ((f.expectedRows() != null && f.expectedRows() != rows)
                || (f.expectedAmountSum() != null && f.expectedAmountSum() != sum)) {
            String message = "수집 완전성 검증 실패: 원천 건수 " + f.expectedRows() + " / 합계 " + f.expectedAmountSum()
                    + ", 적재 가능 건수 " + rows + " / 합계 " + sum;
            throw new IngestFailedException(message);
        }
    }
}
