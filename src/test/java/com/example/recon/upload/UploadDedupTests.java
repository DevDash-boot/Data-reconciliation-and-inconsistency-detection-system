package com.example.recon.upload;

import com.example.recon.support.TestCsv;
import com.example.recon.support.TestDb;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 커밋이 일어나야 확인할 수 있는 중복 업로드 동작 (#79) */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UploadDedupTests {

    private static final String CSV = TestCsv.payments("imp_1,O-1,100,paid,2026-11-01T10:00:00");

    @Autowired UploadService uploadService;
    @Autowired UploadBatchRepository batchRepository;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    @AfterEach
    void cleanUp() {
        TestDb.clean(jdbc);
    }

    @Test
    @DisplayName("동시에 여러 번 올려도 배치는 하나다")
    void concurrentUploadsCreateOneBatch() throws Exception {
        int n = 8;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<UploadResult>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return uploadService.upload(UploadType.PAYMENT, "p.csv", TestCsv.stream(CSV));
                }));
            }
            start.countDown();
            List<UploadResult> results = new ArrayList<>();
            for (Future<UploadResult> f : futures) {
                results.add(f.get());
            }

            assertThat(results).extracting(UploadResult::batchId).containsOnly(results.get(0).batchId());
            assertThat(results).filteredOn(r -> !r.reused()).hasSize(1);
            assertThat(batchRepository.count()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("HTTP: 새로 적재하면 201, 다시 올리면 200 + reused")
    void httpStatus() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "p.csv", "text/csv",
                CSV.getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/api/uploads").file(file).param("type", "PAYMENT")
                        .with(user("a").roles("ADMIN")).with(csrf()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.reused").value(false));
        mvc.perform(multipart("/api/uploads").file(file).param("type", "PAYMENT")
                        .with(user("a").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.reused").value(true));
    }
}
