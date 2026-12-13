package com.example.recon.ingest;

import com.example.recon.upload.OrderCsvMapper;
import com.example.recon.upload.OrderRecord;
import com.example.recon.upload.ParseResult;
import com.example.recon.upload.UploadType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Properties;

/**
 * 지정 폴더의 주문 CSV(orders_yyyyMMdd.csv)를 읽는다. 기간의 모든 날짜 파일이 있어야 한다.
 * 같은 이름의 .ctl (rows=…, amount_sum=…) 이 있으면 통제 값으로 쓴다.
 */
@Component
public class DropFolderFetcher implements SourceFetcher {

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    private final String folder;
    private final boolean requireControlFile;

    public DropFolderFetcher(@Value("${recon.ingest.drop-folder:}") String folder,
                             @Value("${recon.ingest.require-control-file:false}") boolean requireControlFile) {
        this.folder = folder;
        this.requireControlFile = requireControlFile;
    }

    @Override
    public UploadType type() {
        return UploadType.ORDER;
    }

    @Override
    public Fetched fetch(LocalDate from, LocalDate to) {
        if (folder.isBlank()) {
            throw new IngestFailedException("주문 수집 폴더(recon.ingest.drop-folder)가 설정되지 않았습니다");
        }
        StringBuilder csv = new StringBuilder();
        String header = null;
        long rows = 0;
        long sum = 0;
        boolean allControlled = true;
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            String base = "orders_" + d.format(DAY);
            Path file = Path.of(folder, base + ".csv");
            Path control = Path.of(folder, base + ".ctl");
            if (!Files.isRegularFile(file)) {
                throw new IngestFailedException("주문 파일이 없습니다: " + base + ".csv");
            }
            String text = read(file).replace("\r\n", "\n");
            int end = text.indexOf('\n');
            String first = (end < 0 ? text : text.substring(0, end)).replace("﻿", "");
            if (header == null) {
                header = first;
                csv.append(first).append('\n');
            } else if (!header.equals(first)) {
                throw new IngestFailedException("날짜별 주문 파일의 헤더가 다릅니다: " + base + ".csv");
            }
            String body = end < 0 ? "" : text.substring(end + 1);
            csv.append(body);
            if (!body.isEmpty() && !body.endsWith("\n")) {
                csv.append('\n');
            }
            if (Files.isRegularFile(control)) {
                Properties p = new Properties();
                try {
                    p.load(new StringReader(read(control)));
                    long fileRows = Long.parseLong(p.getProperty("rows", "").trim());
                    long fileSum = Long.parseLong(p.getProperty("amount_sum", "").trim());
                    verifyFile(base, text, fileRows, fileSum);
                    rows += fileRows;
                    sum += fileSum;
                } catch (IOException | NumberFormatException e) {
                    throw new IngestFailedException("통제 파일 형식이 잘못되었습니다: " + base + ".ctl");
                }
            } else if (requireControlFile) {
                throw new IngestFailedException("통제 파일이 없습니다: " + base + ".ctl");
            } else {
                allControlled = false;
            }
        }
        String name = "orders_" + from.format(DAY) + (from.equals(to) ? "" : "_" + to.format(DAY)) + ".csv";
        return new Fetched(name, csv.toString(), allControlled ? rows : null, allControlled ? sum : null);
    }

    /** 날짜별로 확인한다. 일부 날짜에만 통제 파일이 있으면 합계 검증은 할 수 없기 때문이다 */
    private static void verifyFile(String base, String csv, long expectedRows, long expectedSum) {
        ParseResult<OrderRecord> parsed = OrderCsvMapper.parse(new StringReader(csv));
        long sum = parsed.valid().stream().mapToLong(OrderRecord::totalAmount).sum();
        if (parsed.validRows() != expectedRows || sum != expectedSum) {
            throw new IngestFailedException("수집 완전성 검증 실패 (" + base + "): 통제 건수 " + expectedRows + " / 합계 "
                    + expectedSum + ", 적재 가능 건수 " + parsed.validRows() + " / 합계 " + sum);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IngestFailedException("파일을 읽을 수 없습니다: " + file.getFileName());
        }
    }
}
