package com.example.recon.upload;

import com.example.recon.common.exception.BadRequestException;
import com.example.recon.metrics.ReconMetrics;
import com.example.recon.source.SourceRowWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.BiConsumer;

/**
 * CSV 를 파싱해 원천 테이블에 저장한다.
 * v13: JPA saveAll 대신 JDBC batch(SourceRowWriter)로 저장한다.
 *
 * 중복 방지 (#79): 같은 유형에서 "파일 바이트 + 매핑" 의 해시가 같으면 적재하지 않고 기존 배치를 돌려준다.
 * 최종 방어는 DB 의 UNIQUE(type, content_hash) 다. force=true 면 해시 없이(NULL) 적재한다.
 */
@Service
@RequiredArgsConstructor
public class UploadService {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final UploadBatchRepository batchRepository;
    private final SourceRowWriter rowWriter;
    private final PlatformTransactionManager transactionManager;
    private final ReconMetrics metrics;

    public UploadResult upload(UploadType type, String fileName, InputStream in) {
        return upload(type, fileName, in, null);
    }

    /** mapping: 사람이 확인한 컬럼 매핑(표준 → 파일 컬럼). null 이면 표준 헤더만 받는다. (#71) */
    public UploadResult upload(UploadType type, String fileName, InputStream in, Map<String, String> mapping) {
        return upload(type, fileName, in, mapping, false);
    }

    public UploadResult upload(UploadType type, String fileName, InputStream in, Map<String, String> mapping,
                               boolean force) {
        return upload(type, fileName, in, mapping, force, null);
    }

    /** 수집(#85)한 표준 CSV 를 같은 검증·적재 경로로 넣는다. 내용이 같으면 기존 배치를 재사용한다 (#79). */
    public UploadResult ingest(UploadType type, String fileName, InputStream in, IngestMeta meta) {
        return upload(type, fileName, in, null, false, meta);
    }

    private UploadResult upload(UploadType type, String fileName, InputStream in, Map<String, String> mapping,
                                boolean force, IngestMeta meta) {
        MessageDigest digest = sha256();
        // 파서가 파일을 끝까지 읽으므로 한 번 읽으면서 해시도 함께 계산한다
        try (Reader reader = new InputStreamReader(new DigestInputStream(in, digest), StandardCharsets.UTF_8)) {
            return switch (type) {
                case PAYMENT -> {
                    ParseResult<PaymentRecord> parsed = PaymentCsvMapper.parse(reader, mapping);
                    yield save(type, fileName, parsed, hash(digest, mapping, force), rowWriter::insertPayments, meta);
                }
                case ORDER -> {
                    ParseResult<OrderRecord> parsed = OrderCsvMapper.parse(reader, mapping);
                    yield save(type, fileName, parsed, hash(digest, mapping, force), rowWriter::insertOrders, meta);
                }
            };
        } catch (IOException e) {
            throw new BadRequestException("파일을 읽을 수 없습니다: " + e.getMessage());
        }
    }

    private <T> UploadResult save(UploadType type, String fileName, ParseResult<T> parsed, String contentHash,
                                  BiConsumer<Long, List<T>> insertRows, IngestMeta meta) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        try {
            UploadResult result = tx.execute(status -> {
                Optional<UploadBatch> existing = find(type, contentHash);
                if (existing.isPresent()) {
                    return UploadResult.of(existing.get(), parsed, true);
                }
                UploadBatch batch = UploadBatch.builder()
                        .type(type).fileName(fit(fileName))
                        .totalRows(parsed.totalRows()).validRows(parsed.validRows()).errorRows(parsed.errorRows())
                        .contentHash(contentHash)
                        .build();
                if (meta != null) {
                    batch.ingestedFrom(meta);
                }
                batchRepository.save(batch);
                insertRows.accept(batch.getId(), parsed.valid());
                return UploadResult.of(batch, parsed, false);
            });
            if (!result.reused()) {
                // 커밋된 새 적재만 센다 (#82)
                metrics.ingested(type.name(), parsed.validRows(), parsed.errorRows());
            }
            return result;
        } catch (DataIntegrityViolationException e) {
            // 같은 파일이 동시에 올라와 UNIQUE 에 걸린 경우: 먼저 커밋한 배치를 돌려준다
            return tx.execute(status -> find(type, contentHash))
                    .map(batch -> UploadResult.of(batch, parsed, true))
                    .orElseThrow(() -> e);
        }
    }

    /** file_name 컬럼(255자)에 맞게 자른다. 이름이 길다고 업로드를 거부하지 않는다. */
    private static String fit(String fileName) {
        if (fileName == null || fileName.codePointCount(0, fileName.length()) <= 255) {
            return fileName;
        }
        return fileName.substring(0, fileName.offsetByCodePoints(0, 255));
    }

    private Optional<UploadBatch> find(UploadType type, String contentHash) {
        return contentHash == null ? Optional.empty() : batchRepository.findByTypeAndContentHash(type, contentHash);
    }

    private static String hash(MessageDigest digest, Map<String, String> mapping, boolean force) {
        if (force) {
            return null;
        }
        if (mapping != null) {
            // 키 순서만 다른 매핑은 같은 매핑이다
            digest.update(JSON.writeValueAsString(new TreeMap<>(mapping)).getBytes(StandardCharsets.UTF_8));
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
