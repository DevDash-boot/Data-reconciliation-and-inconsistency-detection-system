package com.example.recon.upload;

import com.example.recon.common.exception.BadRequestException;
import com.example.recon.source.SourceRowWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * CSV 를 파싱해 원천 테이블에 저장한다.
 * v13: JPA saveAll 대신 JDBC batch(SourceRowWriter)로 저장한다.
 */
@Service
@RequiredArgsConstructor
public class UploadService {

    private final UploadBatchRepository batchRepository;
    private final SourceRowWriter rowWriter;

    @Transactional
    public UploadResult upload(UploadType type, String fileName, InputStream in) {
        return upload(type, fileName, in, null);
    }

    /** mapping: 사람이 확인한 컬럼 매핑(표준 → 파일 컬럼). null 이면 표준 헤더만 받는다. (#71) */
    @Transactional
    public UploadResult upload(UploadType type, String fileName, InputStream in, Map<String, String> mapping) {
        try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return switch (type) {
                case PAYMENT -> uploadPayments(fileName, reader, mapping);
                case ORDER -> uploadOrders(fileName, reader, mapping);
            };
        } catch (IOException e) {
            throw new BadRequestException("파일을 읽을 수 없습니다: " + e.getMessage());
        }
    }

    private UploadResult uploadPayments(String fileName, Reader reader, Map<String, String> mapping) {
        ParseResult<PaymentRecord> parsed = PaymentCsvMapper.parse(reader, mapping);
        UploadBatch batch = saveBatch(UploadType.PAYMENT, fileName, parsed);
        rowWriter.insertPayments(batch.getId(), parsed.valid());
        return UploadResult.of(batch, parsed);
    }

    private UploadResult uploadOrders(String fileName, Reader reader, Map<String, String> mapping) {
        ParseResult<OrderRecord> parsed = OrderCsvMapper.parse(reader, mapping);
        UploadBatch batch = saveBatch(UploadType.ORDER, fileName, parsed);
        rowWriter.insertOrders(batch.getId(), parsed.valid());
        return UploadResult.of(batch, parsed);
    }

    private UploadBatch saveBatch(UploadType type, String fileName, ParseResult<?> parsed) {
        return batchRepository.save(UploadBatch.builder()
                .type(type).fileName(fileName)
                .totalRows(parsed.totalRows()).validRows(parsed.validRows()).errorRows(parsed.errorRows())
                .build());
    }
}
