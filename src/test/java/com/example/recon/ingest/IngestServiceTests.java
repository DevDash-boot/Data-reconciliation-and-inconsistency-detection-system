package com.example.recon.ingest;

import com.example.recon.support.TestDb;
import com.example.recon.upload.UploadBatch;
import com.example.recon.upload.UploadBatchRepository;
import com.example.recon.upload.UploadResult;
import com.example.recon.upload.UploadService;
import com.example.recon.upload.UploadType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class IngestServiceTests {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 1);
    private static final String CSV = "order_no,total_amount,status,ordered_at\nO-1,100,PAID,2026-11-01T10:00:00\n";

    @Autowired UploadService uploadService;
    @Autowired UploadBatchRepository batchRepository;
    @Autowired JdbcTemplate jdbc;
    @TempDir Path dir;

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
    }

    private IngestService service(boolean requireControl) {
        return new IngestService(List.of(new DropFolderFetcher(dir.toString(), requireControl)), uploadService);
    }

    private void file(String name, String content) throws IOException {
        Files.writeString(dir.resolve(name), content);
    }

    @Test
    @DisplayName("통제 값이 맞으면 verified, 같은 기간 재수집은 기존 배치를 재사용한다")
    void ingestAndReuse() throws IOException {
        file("orders_20261101.csv", CSV);
        file("orders_20261101.ctl", "rows=1\namount_sum=100\n");

        UploadResult first = service(true).ingest(UploadType.ORDER, DAY, DAY);
        UploadResult again = service(true).ingest(UploadType.ORDER, DAY, DAY);

        assertThat(again.reused()).isTrue();
        assertThat(again.batchId()).isEqualTo(first.batchId());
        UploadBatch batch = batchRepository.findById(first.batchId()).orElseThrow();
        assertThat(batch.getOrigin()).isEqualTo("API");
        assertThat(batch.getVerified()).isTrue();
        assertThat(batch.getPeriodFrom()).isEqualTo(DAY);
    }

    @Test
    @DisplayName("건수·합계가 다르거나 필수 통제 파일이 없으면 배치를 만들지 않는다")
    void mismatchCreatesNoBatch() throws IOException {
        file("orders_20261101.csv", CSV);
        assertThatThrownBy(() -> service(true).ingest(UploadType.ORDER, DAY, DAY)).hasMessageContaining(".ctl");

        file("orders_20261101.ctl", "rows=2\namount_sum=100\n");
        assertThatThrownBy(() -> service(false).ingest(UploadType.ORDER, DAY, DAY)).hasMessageContaining("검증 실패");
        assertThat(batchRepository.count()).isZero();
    }

    @Test
    @DisplayName("일부 날짜에만 통제 파일이 있어도 그 날짜가 다르면 배치를 만들지 않는다")
    void partialControlStillVerified() throws IOException {
        file("orders_20261101.csv", CSV);
        file("orders_20261101.ctl", "rows=2\namount_sum=100\n");
        file("orders_20261102.csv", CSV.replace("O-1", "O-2"));

        assertThatThrownBy(() -> service(false).ingest(UploadType.ORDER, DAY, DAY.plusDays(1)))
                .hasMessageContaining("orders_20261101");
        assertThat(batchRepository.count()).isZero();
    }
}
