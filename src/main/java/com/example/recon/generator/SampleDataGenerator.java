package com.example.recon.generator;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Properties;
import java.util.Random;

/**
 * 정답(expected)을 알고 있는 샘플 데이터를 생성한다.
 *
 * 출력 파일 (outDir)
 *  - payments.csv            : A (결제 내역)
 *  - orders.csv              : B (주문)
 *  - expected.properties     : 유형별 기대 건수
 *  - expected_mismatches.csv : 기대 불일치 목록 (match_key,type)
 *  - expected-net.properties, expected_mismatches-net.csv : NET 전략의 정답 (partialCancel > 0 일 때만, #78)
 *
 * partialCancel > 0 이면 CSV 에 cancel_amount / refund_amount 컬럼이 붙고, 정상 거래 일부를 부분취소로 바꾼다.
 * 세 가지를 번갈아 만든다.
 *  1) 주문 금액이 환불 후 금액       : EXACT 는 VALUE_DIFF, NET 은 일치
 *  2) 주문에 환불액을 따로 기재      : 둘 다 일치
 *  3) 환불액이 취소액보다 500 적음   : EXACT 는 일치, NET 은 VALUE_DIFF
 *
 * 같은 seed + 같은 설정이면 항상 같은 파일이 만들어진다.
 * 키 형식은 O-0000001 (7자리) 이므로 size 는 9,999,999 이하만 지원한다.
 */
public final class SampleDataGenerator {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final LocalDateTime BASE_TIME = LocalDateTime.of(2026, 11, 1, 0, 0, 0);

    public static final String PAYMENTS_FILE = "payments.csv";
    public static final String ORDERS_FILE = "orders.csv";
    public static final String EXPECTED_FILE = "expected.properties";
    public static final String EXPECTED_MISMATCHES_FILE = "expected_mismatches.csv";
    public static final String EXPECTED_NET_FILE = "expected-net.properties";
    public static final String EXPECTED_NET_MISMATCHES_FILE = "expected_mismatches-net.csv";

    public static final java.time.LocalDate CUTOFF_TO = java.time.LocalDate.of(2026, 11, 30);
    public static final int CUTOFF_GRACE_MINUTES = 30;

    public record Config(int size, double missingInA, double missingInB, double duplicate,
                         double valueDiff, double excluded, long seed, Path outDir, double partialCancel, double cutoff) {

        public Config(int size, double missingInA, double missingInB, double duplicate,
                      double valueDiff, double excluded, long seed, Path outDir, double partialCancel) {
            this(size, missingInA, missingInB, duplicate, valueDiff, excluded, seed, outDir, partialCancel, 0);
        }

        public Config(int size, double missingInA, double missingInB, double duplicate,
                      double valueDiff, double excluded, long seed, Path outDir) {
            this(size, missingInA, missingInB, duplicate, valueDiff, excluded, seed, outDir, 0);
        }

        public Config {
            if (size <= 0 || size > 9_999_999) {
                throw new IllegalArgumentException("size 는 1 ~ 9,999,999 여야 합니다: " + size);
            }
            for (double r : new double[]{missingInA, missingInB, duplicate, valueDiff, excluded, partialCancel, cutoff}) {
                if (r < 0 || r > 1) {
                    throw new IllegalArgumentException("비율은 0 ~ 1 사이여야 합니다: " + r);
                }
            }
            if (missingInA + missingInB + duplicate + valueDiff > 1.0) {
                throw new IllegalArgumentException("불일치 비율의 합이 1 을 넘을 수 없습니다");
            }
            if (outDir == null) {
                throw new IllegalArgumentException("outDir 가 필요합니다");
            }
        }

        public static Config defaults(Path outDir) {
            return new Config(10_000, 0.02, 0.02, 0.01, 0.03, 0.02, 42L, outDir);
        }
    }

    /** 생성 결과의 기대값 */
    public record Expected(int totalA, int totalB, int excludedA, int excludedB,
                           int missingInA, int missingInB, int duplicate, int valueDiff, int tentative) {
        public Expected(int totalA, int totalB, int excludedA, int excludedB,
                        int missingInA, int missingInB, int duplicate, int valueDiff) {
            this(totalA, totalB, excludedA, excludedB, missingInA, missingInB, duplicate, valueDiff, 0);
        }
        public int inScopeA() { return totalA - excludedA; }
        public int inScopeB() { return totalB - excludedB; }
        public int totalMismatches() { return missingInA + missingInB + duplicate + valueDiff; }
    }

    private enum Scenario { NORMAL, MISSING_IN_A, MISSING_IN_B, DUPLICATE, VALUE_DIFF }

    private SampleDataGenerator() {
    }

    public static Expected generate(Config cfg) throws IOException {
        Files.createDirectories(cfg.outDir());

        int nMissA = (int) Math.round(cfg.size() * cfg.missingInA());
        int nMissB = (int) Math.round(cfg.size() * cfg.missingInB());
        int nDup = (int) Math.round(cfg.size() * cfg.duplicate());
        int nDiff = (int) Math.round(cfg.size() * cfg.valueDiff());
        if ((long) nMissA + nMissB + nDup + nDiff > cfg.size()) {
            throw new IllegalArgumentException("불일치 건수의 합이 size 보다 큽니다");
        }
        int nExcluded = (int) Math.round(cfg.size() * cfg.excluded());

        // 시나리오 배정 후 섞기 (건수가 정확히 맞도록 확률이 아니라 개수로 배정)
        Scenario[] scenarios = new Scenario[cfg.size()];
        java.util.Arrays.fill(scenarios, Scenario.NORMAL);
        int idx = 0;
        idx = assign(scenarios, idx, nMissA, Scenario.MISSING_IN_A);
        idx = assign(scenarios, idx, nMissB, Scenario.MISSING_IN_B);
        idx = assign(scenarios, idx, nDup, Scenario.DUPLICATE);
        assign(scenarios, idx, nDiff, Scenario.VALUE_DIFF);

        Random rnd = new Random(cfg.seed());
        for (int i = scenarios.length - 1; i > 0; i--) {
            int j = rnd.nextInt(i + 1);
            Scenario tmp = scenarios[i];
            scenarios[i] = scenarios[j];
            scenarios[j] = tmp;
        }

        int[] counters = new int[3]; // 0: totalA, 1: totalB, 2: paymentSeq
        boolean partial = cfg.partialCancel() > 0;
        int nPartial = (int) Math.round(cfg.size() * cfg.partialCancel());
        int done = 0;          // 만든 부분취소 건수
        int exactOnly = 0;     // 1) 번 유형 (EXACT 만 불일치)
        int netOnly = 0;       // 3) 번 유형 (NET 만 불일치)
        int nCutoff = (int) Math.round(cfg.size() * cfg.cutoff());
        int cutoffMissingA = 0;
        int cutoffMissingB = 0;
        Random cancelRnd = new Random(cfg.seed() + 1);   // 기존 난수 순서를 바꾸지 않는다

        try (BufferedWriter wa = Files.newBufferedWriter(cfg.outDir().resolve(PAYMENTS_FILE), StandardCharsets.UTF_8);
             BufferedWriter wb = Files.newBufferedWriter(cfg.outDir().resolve(ORDERS_FILE), StandardCharsets.UTF_8);
             BufferedWriter we = Files.newBufferedWriter(cfg.outDir().resolve(EXPECTED_MISMATCHES_FILE), StandardCharsets.UTF_8);
             // 부분취소가 없으면 NET 정답 파일은 만들지 않고 버린다
             BufferedWriter wn = partial
                     ? Files.newBufferedWriter(cfg.outDir().resolve(EXPECTED_NET_MISMATCHES_FILE), StandardCharsets.UTF_8)
                     : new BufferedWriter(Writer.nullWriter())) {

            wa.write("payment_id,merchant_uid,amount,status,paid_at" + (partial ? ",cancel_amount" : "") + "\n");
            wb.write("order_no,total_amount,status,ordered_at" + (partial ? ",refund_amount" : "") + "\n");
            we.write("match_key,type\n");
            wn.write("match_key,type\n");
            String zero = partial ? ",0" : "";

            for (int i = 0; i < cfg.size(); i++) {
                String key = "O-" + pad(i + 1, 7);
                long amount = 1000L + rnd.nextInt(200) * 500L;
                boolean cancelled = rnd.nextInt(10) == 0;
                String ts = BASE_TIME.plusSeconds((i * 7L) % (30L * 86400)).format(TS);
                String aStatus = cancelled ? "cancelled" : "paid";
                String bStatus = cancelled ? "CANCELED" : "PAID";

                switch (scenarios[i]) {
                    case NORMAL -> {
                        if (done < nPartial && !cancelled) {
                            long cancel = 500L * (1 + cancelRnd.nextInt((int) (amount / 500) - 1));
                            long total = amount;
                            long refund = cancel;
                            switch (done % 3) {
                                case 0 -> {
                                    total = amount - cancel;
                                    refund = 0;
                                    exactOnly++;
                                    we.write(key + ",VALUE_DIFF\n");
                                }
                                case 2 -> {
                                    refund = cancel - 500;
                                    netOnly++;
                                    wn.write(key + ",VALUE_DIFF\n");
                                }
                                default -> { }
                            }
                            writeA(wa, counters, key, amount, "partial_cancelled", ts, "," + cancel);
                            writeB(wb, counters, key, total, bStatus, ts, "," + refund);
                            done++;
                        } else {
                            writeA(wa, counters, key, amount, aStatus, ts, zero);
                            writeB(wb, counters, key, amount, bStatus, ts, zero);
                        }
                    }
                    case MISSING_IN_A -> {
                        writeB(wb, counters, key, amount, bStatus, ts, zero);
                        expect(we, wn, key + ",MISSING_IN_A\n");
                    }
                    case MISSING_IN_B -> {
                        writeA(wa, counters, key, amount, aStatus, ts, zero);
                        expect(we, wn, key + ",MISSING_IN_B\n");
                    }
                    case DUPLICATE -> {
                        if (rnd.nextBoolean()) {   // A 에 2건
                            writeA(wa, counters, key, amount, aStatus, ts, zero);
                            writeA(wa, counters, key, amount, aStatus, ts, zero);
                            writeB(wb, counters, key, amount, bStatus, ts, zero);
                        } else {                   // B 에 2건
                            writeA(wa, counters, key, amount, aStatus, ts, zero);
                            writeB(wb, counters, key, amount, bStatus, ts, zero);
                            writeB(wb, counters, key, amount, bStatus, ts, zero);
                        }
                        expect(we, wn, key + ",DUPLICATE\n");
                    }
                    case VALUE_DIFF -> {
                        if (rnd.nextBoolean()) {   // 금액 불일치
                            writeA(wa, counters, key, amount, aStatus, ts, zero);
                            writeB(wb, counters, key, amount - 500, bStatus, ts, zero);
                        } else {                   // 상태 불일치
                            writeA(wa, counters, key, amount, "paid", ts, zero);
                            writeB(wb, counters, key, amount, "CANCELED", ts, zero);
                        }
                        expect(we, wn, key + ",VALUE_DIFF\n");
                    }
                }
            }

            // 경계 근처 행: 3개 중 1) 자정을 넘는 정상 거래 2) 결제만 3) 주문만
            String late = CUTOFF_TO.atTime(23, 59).format(TS);
            String next = CUTOFF_TO.plusDays(1).atTime(0, 1).format(TS);
            for (int j = 0; j < nCutoff; j++) {
                String key = "C-" + pad(j + 1, 7);
                switch (j % 3) {
                    case 0 -> {
                        writeB(wb, counters, key, 1000, "PAID", late, zero);
                        writeA(wa, counters, key, 1000, "paid", next, zero);
                    }
                    case 1 -> {
                        writeA(wa, counters, key, 1000, "paid", late, zero);
                        expect(we, wn, key + ",MISSING_IN_B\n");
                        cutoffMissingB++;
                    }
                    default -> {
                        writeB(wb, counters, key, 1000, "PAID", late, zero);
                        expect(we, wn, key + ",MISSING_IN_A\n");
                        cutoffMissingA++;
                    }
                }
            }

            // 대조 범위 밖 행 (결제 ready/failed, 주문 PENDING) : 불일치로 잡히면 안 된다
            for (int j = 1; j <= nExcluded; j++) {
                String ts = BASE_TIME.plusSeconds(j).format(TS);
                writeA(wa, counters, "X-A-" + pad(j, 7), 1000, (j % 2 == 0) ? "ready" : "failed", ts, zero);
                writeB(wb, counters, "X-B-" + pad(j, 7), 1000, "PENDING", ts, zero);
            }
        }

        // 날짜 경계 행 (#83): 대조 기간 2026-11-01 ~ CUTOFF_TO, 유예 CUTOFF_GRACE_MINUTES 분으로 대조할 때의 정답
        int tentative = cutoffMissingA + cutoffMissingB;
        Expected expected = new Expected(counters[0], counters[1], nExcluded, nExcluded,
                nMissA + cutoffMissingA, nMissB + cutoffMissingB, nDup, nDiff + exactOnly, tentative);
        writeExpected(cfg, EXPECTED_FILE, expected);
        if (partial) {
            writeExpected(cfg, EXPECTED_NET_FILE, new Expected(counters[0], counters[1], nExcluded, nExcluded,
                    nMissA + cutoffMissingA, nMissB + cutoffMissingB, nDup, nDiff + netOnly, tentative));
        }
        return expected;
    }

    /** 이전에 생성된 expected.properties 를 읽는다. */
    public static Expected readExpected(Path dir) throws IOException {
        return readExpected(dir, EXPECTED_FILE);
    }

    public static Expected readExpected(Path dir, String fileName) throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(dir.resolve(fileName), StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return new Expected(
                Integer.parseInt(p.getProperty("total_a")),
                Integer.parseInt(p.getProperty("total_b")),
                Integer.parseInt(p.getProperty("excluded_a")),
                Integer.parseInt(p.getProperty("excluded_b")),
                Integer.parseInt(p.getProperty("missing_in_a")),
                Integer.parseInt(p.getProperty("missing_in_b")),
                Integer.parseInt(p.getProperty("duplicate")),
                Integer.parseInt(p.getProperty("value_diff")),
                Integer.parseInt(p.getProperty("tentative", "0")));
    }

    private static void writeExpected(Config cfg, String fileName, Expected e) throws IOException {
        String body = "size=" + cfg.size() + "\n"
                + "seed=" + cfg.seed() + "\n"
                + "total_a=" + e.totalA() + "\n"
                + "total_b=" + e.totalB() + "\n"
                + "excluded_a=" + e.excludedA() + "\n"
                + "excluded_b=" + e.excludedB() + "\n"
                + "in_scope_a=" + e.inScopeA() + "\n"
                + "in_scope_b=" + e.inScopeB() + "\n"
                + "missing_in_a=" + e.missingInA() + "\n"
                + "missing_in_b=" + e.missingInB() + "\n"
                + "duplicate=" + e.duplicate() + "\n"
                + "value_diff=" + e.valueDiff() + "\n"
                + (cfg.cutoff() > 0 ? "tentative=" + e.tentative() + "\n" : "");
        Files.writeString(cfg.outDir().resolve(fileName), body, StandardCharsets.UTF_8);
    }

    private static int assign(Scenario[] arr, int from, int count, Scenario s) {
        for (int i = 0; i < count; i++) {
            arr[from + i] = s;
        }
        return from + count;
    }

    private static void writeA(BufferedWriter w, int[] c, String key, long amount, String status, String ts,
                               String extra) throws IOException {
        c[2]++;
        w.write("imp_" + pad(c[2], 8) + "," + key + "," + amount + "," + status + "," + ts + extra + "\n");
        c[0]++;
    }

    private static void writeB(BufferedWriter w, int[] c, String key, long amount, String status, String ts,
                               String extra) throws IOException {
        w.write(key + "," + amount + "," + status + "," + ts + extra + "\n");
        c[1]++;
    }

    /** 두 전략의 정답이 같은 불일치 */
    private static void expect(BufferedWriter exact, BufferedWriter net, String line) throws IOException {
        exact.write(line);
        net.write(line);
    }

    private static String pad(int n, int width) {
        String s = Integer.toString(n);
        return "0".repeat(Math.max(0, width - s.length())) + s;
    }
}
