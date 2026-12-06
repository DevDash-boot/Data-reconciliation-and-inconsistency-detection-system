package com.example.recon.dashboard;

import com.example.recon.job.JobResponse;

import java.util.List;
import java.util.Map;

/**
 * Job 요약 프롬프트. 숫자와 증감은 모두 서버가 계산해서 넣는다. (#68, ADR-009)
 */
final class JobSummaryPrompt {

    static final String SYSTEM = """
            당신은 결제 데이터와 주문 데이터를 대조하는 시스템의 운영 담당자에게 대조 Job 결과를 요약해 준다.
            서버가 계산한 숫자를 받아, 무엇이 달라졌고 운영자가 무엇을 먼저 확인해야 하는지 설명한다.

            용어
            - A 는 외부 결제(PortOne), B 는 내부 주문이다.
            - MISSING_IN_A: 주문은 있는데 결제가 없다. MISSING_IN_B: 결제는 됐는데 주문이 없다.
            - DUPLICATE: 한쪽에 같은 키가 2건 이상. VALUE_DIFF: 키는 같지만 금액이나 상태가 다르다.
            - excluded 는 대조 범위 규칙으로 뺀 행이다 (결제 ready/failed, 주문 PENDING).
            - mismatch_status 는 이번 Job 의 불일치가 지금 어떤 처리 상태인지다 (OPEN, RESOLVED, IGNORED).

            규칙
            - 숫자는 <job_facts> 에 있는 값만 쓴다. 비율이나 합계를 새로 계산하지 않는다. 증감은 delta 값을 그대로 인용한다.
            - previous_job 이 없으면 비교하지 말고 이번 결과만 설명한다.
            - 원인은 단정하지 말고 가능성으로 쓴다.
            - 모든 답은 한국어로 쓴다.
            """;

    private JobSummaryPrompt() {
    }

    static String user(JobResponse job, JobResponse previous, Map<String, Long> statusCounts,
                       List<DailyCount> daily) {
        StringBuilder sb = new StringBuilder("<job_facts>\n");
        appendJob(sb, "current_job", job);
        if (previous == null) {
            sb.append("previous_job: 없음 (첫 성공 Job)\n");
        } else {
            appendJob(sb, "previous_job", previous);
            sb.append("delta (current - previous):\n");
            delta(sb, "total_a", job.totalA(), previous.totalA());
            delta(sb, "total_b", job.totalB(), previous.totalB());
            delta(sb, "MISSING_IN_A", job.missingInA(), previous.missingInA());
            delta(sb, "MISSING_IN_B", job.missingInB(), previous.missingInB());
            delta(sb, "DUPLICATE", job.duplicate(), previous.duplicate());
            delta(sb, "VALUE_DIFF", job.valueDiff(), previous.valueDiff());
            delta(sb, "mismatches", mismatches(job), mismatches(previous));
        }
        sb.append("mismatch_status (current_job):");
        statusCounts.forEach((k, v) -> sb.append(' ').append(k).append('=').append(v));
        sb.append('\n');
        if (!daily.isEmpty()) {
            sb.append("daily_found_all_jobs (최근 14일, 날짜=건수):");
            daily.forEach(d -> sb.append(' ').append(d.date()).append('=').append(d.count()));
            sb.append('\n');
        }
        sb.append("</job_facts>\n\n이 Job 의 결과를 요약해 주세요.");
        return sb.toString();
    }

    static int mismatches(JobResponse j) {
        return j.missingInA() + j.missingInB() + j.duplicate() + j.valueDiff();
    }

    private static void appendJob(StringBuilder sb, String label, JobResponse j) {
        sb.append(label).append(": id=").append(j.id())
                .append(" strategy=").append(j.strategy())
                .append(" finished_at=").append(j.finishedAt())
                .append(" total_a=").append(j.totalA()).append(" total_b=").append(j.totalB())
                .append(" excluded_a=").append(j.excludedA()).append(" excluded_b=").append(j.excludedB())
                .append(" MISSING_IN_A=").append(j.missingInA()).append(" MISSING_IN_B=").append(j.missingInB())
                .append(" DUPLICATE=").append(j.duplicate()).append(" VALUE_DIFF=").append(j.valueDiff())
                .append(" mismatches=").append(mismatches(j)).append('\n');
    }

    private static void delta(StringBuilder sb, String name, int current, int previous) {
        int d = current - previous;
        sb.append("  ").append(name).append(": ").append(d > 0 ? "+" : "").append(d).append('\n');
    }
}
