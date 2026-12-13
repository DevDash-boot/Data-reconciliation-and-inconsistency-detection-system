package com.example.recon.upload;

import com.example.recon.source.SourceOrderRepository;
import com.example.recon.source.SourcePaymentRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class UploadServiceTests {

    @Autowired UploadService uploadService;
    @Autowired UploadBatchRepository batchRepository;
    @Autowired SourcePaymentRepository paymentRepository;
    @Autowired SourceOrderRepository orderRepository;

    private static ByteArrayInputStream bytes(String s) {
        return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("결제 CSV 를 업로드하면 정상 행만 저장되고 이력이 남는다")
    void uploadPayments() {
        String csv = "payment_id,merchant_uid,amount,status,paid_at\n"
                + "imp_1,O-1,30000,paid,2026-11-01T10:00:00\n"
                + "imp_2,O-2,xx,paid,2026-11-01T10:00:00\n";

        UploadResult result = uploadService.upload(UploadType.PAYMENT, "p.csv", bytes(csv));

        assertThat(result.totalRows()).isEqualTo(2);
        assertThat(result.validRows()).isEqualTo(1);
        assertThat(result.errorRows()).isEqualTo(1);
        assertThat(paymentRepository.countByBatchId(result.batchId())).isEqualTo(1);
        assertThat(batchRepository.findById(result.batchId()).orElseThrow().getValidRows()).isEqualTo(1);
    }

    @Test
    @DisplayName("주문 CSV 를 업로드하면 주문 테이블에 저장된다")
    void uploadOrders() {
        String csv = "order_no,total_amount,status,ordered_at\n"
                + "O-1,30000,PAID,2026-11-01T10:00:00\n";

        UploadResult result = uploadService.upload(UploadType.ORDER, "o.csv", bytes(csv));

        assertThat(orderRepository.countByBatchId(result.batchId())).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 파일을 다시 올리면 같은 배치를 돌려주고, 유형·매핑·force 가 다르면 새로 적재한다 (#79)")
    void duplicateUpload() {
        String csv = "payment_id,merchant_uid,amount,status,paid_at\n"
                + "imp_1,O-1,30000,paid,2026-11-01T10:00:00\n";

        UploadResult first = uploadService.upload(UploadType.PAYMENT, "p.csv", bytes(csv));
        UploadResult again = uploadService.upload(UploadType.PAYMENT, "renamed.csv", bytes(csv));

        assertThat(first.reused()).isFalse();
        assertThat(again.reused()).isTrue();
        assertThat(again.batchId()).isEqualTo(first.batchId());
        assertThat(paymentRepository.countByBatchId(first.batchId())).isEqualTo(1);

        Map<String, String> mapping = Map.of("payment_id", "payment_id", "merchant_uid", "merchant_uid",
                "amount", "amount", "status", "status", "paid_at", "paid_at");
        UploadResult mapped = uploadService.upload(UploadType.PAYMENT, "p.csv", bytes(csv), mapping);
        assertThat(mapped.batchId()).isNotEqualTo(first.batchId());

        UploadResult forced = uploadService.upload(UploadType.PAYMENT, "p.csv", bytes(csv), null, true);
        assertThat(forced.reused()).isFalse();
        assertThat(batchRepository.findById(forced.batchId()).orElseThrow().getContentHash()).isNull();
    }

    @Test
    @DisplayName("긴 값이 섞여도 나머지 행은 적재하고, 긴 파일 이름은 잘라 저장한다")
    void tooLongValuesDoNotFailWholeFile() {
        String csv = "order_no,total_amount,status,ordered_at\n"
                + "K".repeat(300) + ",100,PAID,2026-11-01T10:00:00\n"
                + "O-long-9,100,PAID,2026-11-01T10:00:00\n";

        UploadResult result = uploadService.upload(UploadType.ORDER, "f".repeat(300) + ".csv", bytes(csv));

        assertThat(result.validRows()).isEqualTo(1);
        assertThat(result.errorRows()).isEqualTo(1);
        assertThat(orderRepository.countByBatchId(result.batchId())).isEqualTo(1);
        assertThat(batchRepository.findById(result.batchId()).orElseThrow().getFileName()).hasSize(255);
    }
}
