package com.example.recon.matching;

import com.example.recon.mismatch.MismatchType;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 날짜 경계 유예 (#83). 읽는 범위는 [from-grace, to+1일+grace) 로 넓히고, 보고하는 범위는 그대로 둔다.
 * 키의 대표 시각(양쪽 대상 행 중 가장 이른 occurredAt)이 기간 안인 키만 남기므로,
 * 경계를 넘는 키는 한 기간의 Job 에만 속한다. 판정에는 행 데이터와 요청 값만 쓴다.
 */
public final class GraceWindow {

    public static final String CUTOFF = "CUTOFF";

    /** 보고 대상 행과, 어느 쪽에도 세지 않은(기간 밖) 행 수 */
    public record Scoped(ScopeRules.Scoped a, ScopeRules.Scoped b, int outOfPeriodA, int outOfPeriodB) {
    }

    private final Period period;
    private final int graceMinutes;

    public GraceWindow(Period period, int graceMinutes) {
        this.period = period;
        this.graceMinutes = graceMinutes;
    }

    public Scoped apply(List<Row> rawA, List<Row> rawB) {
        List<Row> windowA = widen(rawA);
        List<Row> windowB = widen(rawB);
        ScopeRules.Scoped a = ScopeRules.scopeA(windowA);
        ScopeRules.Scoped b = ScopeRules.scopeB(windowB);

        Map<String, LocalDateTime> first = new HashMap<>();
        for (List<Row> side : List.of(a.rows(), b.rows())) {
            for (Row r : side) {
                first.merge(r.key(), r.occurredAt(), (x, y) -> x.isBefore(y) ? x : y);
            }
        }
        List<Row> keptA = reported(a.rows(), first);
        List<Row> keptB = reported(b.rows(), first);
        // 대상이 아닌 상태의 행은 자기 시각이 기간 안일 때만 제외 건수로 센다
        int excludedA = (int) windowA.stream().filter(r -> !ScopeRules.inScopeA(r.status()) && period.contains(r.occurredAt())).count();
        int excludedB = (int) windowB.stream().filter(r -> !ScopeRules.inScopeB(r.status()) && period.contains(r.occurredAt())).count();
        return new Scoped(new ScopeRules.Scoped(keptA, excludedA), new ScopeRules.Scoped(keptB, excludedB),
                rawA.size() - keptA.size() - excludedA, rawB.size() - keptB.size() - excludedB);
    }

    /** 상대편 데이터가 아직 안 들어왔을 수 있는(기간 끝에서 grace 안쪽의) 단독 행 키를 보류로 표시한다 */
    public ReconciliationResult mark(ReconciliationResult result, Scoped scoped) {
        if (graceMinutes == 0) {
            return result;
        }
        LocalDateTime cutoff = period.to().plusDays(1).atStartOfDay().minusMinutes(graceMinutes);
        Set<String> late = new HashSet<>();
        for (List<Row> side : List.of(scoped.a().rows(), scoped.b().rows())) {
            for (Row r : side) {
                if (!r.occurredAt().isBefore(cutoff)) {
                    late.add(r.key());
                }
            }
        }
        return new ReconciliationResult(result.items().stream()
                .map(it -> (it.type() == MismatchType.MISSING_IN_A || it.type() == MismatchType.MISSING_IN_B)
                        && late.contains(it.key()) ? it.tentativeBecause(CUTOFF) : it)
                .toList());
    }

    private List<Row> widen(List<Row> raw) {
        LocalDateTime start = period.from().atStartOfDay().minusMinutes(graceMinutes);
        LocalDateTime end = period.to().plusDays(1).atStartOfDay().plusMinutes(graceMinutes);
        return raw.stream().filter(r -> !r.occurredAt().isBefore(start) && r.occurredAt().isBefore(end)).toList();
    }

    private List<Row> reported(List<Row> rows, Map<String, LocalDateTime> first) {
        List<Row> kept = new ArrayList<>(rows.size());
        for (Row r : rows) {
            if (period.contains(first.get(r.key()))) {
                kept.add(r);
            }
        }
        return kept;
    }
}
