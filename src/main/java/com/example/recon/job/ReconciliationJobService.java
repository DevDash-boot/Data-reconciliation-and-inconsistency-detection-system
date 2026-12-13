package com.example.recon.job;

import com.example.recon.common.exception.BadRequestException;
import com.example.recon.common.exception.ConflictException;
import com.example.recon.common.exception.JobFailedException;
import com.example.recon.common.exception.NotFoundException;
import com.example.recon.matching.ExactMatchStrategy;
import com.example.recon.matching.GraceWindow;
import com.example.recon.matching.MatchingStrategies;
import com.example.recon.matching.MatchingStrategy;
import com.example.recon.matching.Period;
import com.example.recon.matching.ReconciliationEngine;
import com.example.recon.matching.ReconciliationResult;
import com.example.recon.matching.Row;
import com.example.recon.matching.ScopeRules;
import com.example.recon.mismatch.MismatchBatchWriter;
import com.example.recon.mismatch.MismatchStatusService;
import com.example.recon.mismatch.MismatchType;
import com.example.recon.upload.UploadBatch;
import com.example.recon.upload.UploadBatchRepository;
import com.example.recon.upload.UploadType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 대조 Job 실행 (동기).
 *
 * v16: 멱등성 (아래 "멱등성 정책" 참고)
 * v14: 실행 방식 두 가지
 *  - IN_MEMORY : 전체를 읽어 한 번에 대조
 *  - CHUNKED   : 키 해시로 N 개 청크로 나눠, 청크마다 읽기 -> 대조 -> 저장 후 메모리를 비운다
 *
 * 두 방식은 같은 process() 를 쓰므로 결과가 같아야 한다. (같은 키는 항상 같은 청크로 가므로 경계 문제가 없다)
 * 멱등성 정책 (#16)
 *  - "동일 Job" = 결제 배치 + 주문 배치 + 전략 + 대조 기간  (jobKey, 기간이 없으면 앞의 셋)
 *  - 같은 요청이 다시 오면 이미 SUCCESS 인 Job 을 그대로 돌려준다 (reused=true), 새로 계산하지 않는다
 *  - force=true 면 기존 Job 을 SUPERSEDED 로 남기고 새 Job 을 실행한다 (#80, ADR-014)
 *    새 Job 이 성공하면 같은 키·같은 유형의 처리 상태를 이어받고, 실패하면 기존 Job 을 SUCCESS 로 되돌린다
 *  - 같은 Job 이 PENDING/RUNNING 이면 409 (동시 실행 방지)
 *  - FAILED 인 Job 은 같은 요청으로 다시 실행할 수 있다
 *  - 최종 방어선은 DB: reconciliation_job.active_key UNIQUE
 *
 * 트랜잭션 구조는 v9 와 같다: Job 생성 커밋 -> 대조+저장 한 트랜잭션 -> 실패 시 별도 트랜잭션에서 FAILED.
 */
@Service
@Slf4j
public class ReconciliationJobService {

    private final UploadBatchRepository batchRepository;
    private final ReconciliationJobRepository jobRepository;
    private final RowLoader rowLoader;
    private final MismatchBatchWriter mismatchWriter;
    private final JobCleanup jobCleanup;
    private final MismatchStatusService statusService;
    private final PlatformTransactionManager transactionManager;
    private final int partitions;
    private final String defaultMode;
    private final ApplicationEventPublisher events;

    public ReconciliationJobService(UploadBatchRepository batchRepository,
                                    ReconciliationJobRepository jobRepository,
                                    RowLoader rowLoader,
                                    MismatchBatchWriter mismatchWriter,
                                    JobCleanup jobCleanup,
                                    MismatchStatusService statusService,
                                    PlatformTransactionManager transactionManager,
                                    @Value("${recon.chunk.partitions:16}") int partitions,
                                    @Value("${recon.engine.default-mode:IN_MEMORY}") String defaultMode,
                                    ApplicationEventPublisher events) {
        this.batchRepository = batchRepository;
        this.jobRepository = jobRepository;
        this.rowLoader = rowLoader;
        this.mismatchWriter = mismatchWriter;
        this.jobCleanup = jobCleanup;
        this.statusService = statusService;
        this.transactionManager = transactionManager;
        this.partitions = partitions;
        this.defaultMode = defaultMode;
        this.events = events;
    }

    public JobResponse run(JobRequest request) {
        if (request == null || request.paymentBatchId() == null || request.orderBatchId() == null) {
            throw new BadRequestException("paymentBatchId, orderBatchId 가 필요합니다");
        }
        MatchingStrategy strategy = resolveStrategy(request.strategy());
        ExecutionMode mode = resolveMode(request.mode());
        Period period = resolvePeriod(request.periodFrom(), request.periodTo());
        int grace = request.graceMinutes() == null ? 0 : request.graceMinutes();
        if (grace < 0 || grace > 1440) {
            throw new BadRequestException("graceMinutes 는 0 ~ 1440 이어야 합니다: " + grace);
        }
        if (grace > 0 && period == null) {
            throw new BadRequestException("graceMinutes 는 periodFrom, periodTo 와 함께 지정해야 합니다");
        }
        requireBatch(request.paymentBatchId(), UploadType.PAYMENT);
        requireBatch(request.orderBatchId(), UploadType.ORDER);

        String jobKey = request.paymentBatchId() + ":" + request.orderBatchId() + ":" + strategy.name()
                + (period == null ? "" : ":" + period)
                + (grace == 0 ? "" : "+g" + grace);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        // 1) 동일 Job 이 이미 있는지 확인
        JobResponse existing = tx.execute(status -> jobRepository.findByActiveKey(jobKey)
                .map(j -> JobResponse.from(j, null, true)).orElse(null));
        if (existing != null) {
            if (!"SUCCESS".equals(existing.status())) {
                throw new ConflictException("동일한 Job(#" + existing.id() + ")이 이미 실행 중입니다 (상태: "
                        + existing.status() + ")");
            }
            if (!request.forceRun()) {
                log.info("동일한 Job #{} 의 결과를 재사용합니다", existing.id());
                return existing;
            }
            log.info("force=true: 기존 Job #{} 를 대체하고 다시 계산합니다", existing.id());
        }
        Long previousId = existing == null ? null : existing.id();

        // 2) Job 생성. active_key UNIQUE 가 동시에 같은 Job 을 만드는 것을 막는다
        Long jobId;
        try {
            jobId = tx.execute(status -> {
                // 기존 Job 의 active_key 를 먼저 비워야 새 Job 이 들어갈 수 있다. 한 트랜잭션이라 함께 취소된다
                ReconciliationJob previous = previousId == null ? null : supersede(previousId);
                ReconciliationJob job = jobRepository.saveAndFlush(ReconciliationJob.builder()
                        .paymentBatch(batchRepository.getReferenceById(request.paymentBatchId()))
                        .orderBatch(batchRepository.getReferenceById(request.orderBatchId()))
                        .strategy(strategy.name())
                        .jobKey(jobKey)
                        .periodFrom(period == null ? null : period.from())
                        .periodTo(period == null ? null : period.to())
                        .graceMinutes(grace)
                        .build());
                job.markRunning();
                if (previous != null) {
                    previous.supersededBy(job.getId());
                }
                return job.getId();
            });
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("동일한 Job 이 동시에 실행 중입니다. 잠시 후 다시 요청하세요");
        }

        // 3) 실행
        try {
            JobResponse result = tx.execute(status -> execute(jobId, strategy, mode));
            // 커밋이 끝난 뒤 알린다. 받는 쪽(AI 요약 #68)의 실패가 Job 결과에 영향을 주지 않게 한다
            events.publishEvent(new JobSucceededEvent(jobId));
            return result;
        } catch (RuntimeException e) {
            log.error("Job #{} 실행 실패", jobId, e);
            tx.executeWithoutResult(status -> fail(jobId, e.getMessage()));
            events.publishEvent(new JobFailedEvent(jobId));
            throw new JobFailedException(jobId, e.getMessage(), e);
        }
    }

    /**
     * 같은 날짜를 새 데이터로 다시 대조했을 때 이전 Job 을 대체 처리한다 (#86).
     * 새 Job 의 이어받기가 끝난 뒤에 부른다. 그래야 남은 불일치가 두 Job 에 겹쳐 보이지 않는다.
     */
    @Transactional
    public void replace(long previousId, long newId) {
        jobRepository.findById(previousId)
                .filter(j -> j.getStatus() == JobStatus.SUCCESS)
                .ifPresent(previous -> {
                    previous.markSuperseded();
                    previous.supersededBy(newId);
                    jobRepository.save(previous);
                });
    }

    private ReconciliationJob supersede(long jobId) {
        ReconciliationJob previous = jobRepository.findById(jobId)
                .filter(j -> j.getStatus() == JobStatus.SUCCESS)
                .orElseThrow(() -> new ConflictException("Job #" + jobId + " 의 상태가 바뀌었습니다. 다시 요청하세요"));
        previous.markSuperseded();
        jobRepository.saveAndFlush(previous);
        return previous;
    }

    private void fail(long jobId, String message) {
        jobRepository.findById(jobId).ifPresent(job -> {
            job.markFailed(message);
            jobRepository.saveAndFlush(job);   // 새 Job 의 active_key 를 먼저 비운다
            jobRepository.findBySupersededByJobId(jobId)
                    .ifPresent(ReconciliationJob::restoreFromSuperseded);
        });
    }

    private JobResponse execute(Long jobId, MatchingStrategy strategy, ExecutionMode mode) {
        ReconciliationJob job = jobRepository.findById(jobId).orElseThrow();
        long paymentBatchId = job.getPaymentBatch().getId();
        long orderBatchId = job.getOrderBatch().getId();
        ReconciliationEngine engine = new ReconciliationEngine(strategy);
        Totals totals = new Totals();
        Period period = job.getPeriodFrom() == null ? null : new Period(job.getPeriodFrom(), job.getPeriodTo());
        GraceWindow window = period == null ? null : new GraceWindow(period, job.getGraceMinutes());

        if (mode == ExecutionMode.IN_MEMORY) {
            long t0 = System.nanoTime();
            List<Row> rawA = rowLoader.loadPayments(paymentBatchId);
            List<Row> rawB = rowLoader.loadOrders(orderBatchId);
            totals.loadNs += System.nanoTime() - t0;
            process(jobId, rawA, rawB, window, engine, totals);
        } else {
            for (int p = 0; p < partitions; p++) {
                long t0 = System.nanoTime();
                List<Row> rawA = rowLoader.loadPayments(paymentBatchId, partitions, p);
                List<Row> rawB = rowLoader.loadOrders(orderBatchId, partitions, p);
                totals.loadNs += System.nanoTime() - t0;
                process(jobId, rawA, rawB, window, engine, totals);
                log.debug("Job #{} 청크 {}/{} 완료 (A {}행, B {}행)", jobId, p + 1, partitions, rawA.size(), rawB.size());
            }
        }

        job.markSuccess(totals.toSummary());
        // 재실행이면 처리 상태를 이어받는다. 저장과 같은 트랜잭션이라 전부 또는 전무
        jobRepository.findBySupersededByJobId(jobId)
                .ifPresent(previous -> statusService.inherit(previous.getId(), jobId));
        Map<String, Long> timings = new LinkedHashMap<>();
        timings.put("loadMs", totals.loadNs / 1_000_000);
        timings.put("compareMs", totals.compareNs / 1_000_000);
        timings.put("saveMs", totals.saveNs / 1_000_000);
        log.info("Job #{} 완료 ({}): A={}, B={}, 불일치={}, 시간={}, 힙={}", jobId, mode,
                totals.totalA, totals.totalB, totals.missingInA + totals.missingInB + totals.duplicate + totals.valueDiff,
                timings, heapUsage());
        return JobResponse.from(job, timings, false);
    }

    /**
     * 현재 JVM 힙 사용량을 "사용MB/최대MB" 로 돌려준다. (#6 메모리 사용량 로그)
     * GC 시점에 따라 값이 흔들리는 대략적인 값이다.
     */
    private static String heapUsage() {
        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long maxMb = rt.maxMemory() / (1024 * 1024);
        return usedMb + "MB/" + maxMb + "MB";
    }

    /** 범위 규칙 적용 -> 대조 -> 불일치 저장. 두 방식이 공통으로 쓴다. */
    private void process(long jobId, List<Row> rawA, List<Row> rawB, GraceWindow window,
                         ReconciliationEngine engine, Totals t) {
        long c0 = System.nanoTime();
        // 기간(+유예)을 먼저 거른다. 보고하지 않는 행은 outOfPeriod 로만 센다
        GraceWindow.Scoped windowed = null;
        ScopeRules.Scoped a;
        ScopeRules.Scoped b;
        if (window != null) {
            windowed = window.apply(rawA, rawB);
            a = windowed.a();
            b = windowed.b();
            t.outOfPeriodA += windowed.outOfPeriodA();
            t.outOfPeriodB += windowed.outOfPeriodB();
        } else {
            a = ScopeRules.scopeA(rawA);
            b = ScopeRules.scopeB(rawB);
        }
        ReconciliationResult result = engine.reconcile(a.rows(), b.rows());
        if (window != null) {
            result = window.mark(result, windowed);
        }
        long c1 = System.nanoTime();
        mismatchWriter.insertAll(jobId, result.items());
        long c2 = System.nanoTime();

        t.compareNs += c1 - c0;
        t.saveNs += c2 - c1;
        t.totalA += a.rows().size();
        t.totalB += b.rows().size();
        t.excludedA += a.excluded();
        t.excludedB += b.excluded();
        t.missingInA += result.count(MismatchType.MISSING_IN_A);
        t.missingInB += result.count(MismatchType.MISSING_IN_B);
        t.duplicate += result.count(MismatchType.DUPLICATE);
        t.valueDiff += result.count(MismatchType.VALUE_DIFF);
    }

    @Transactional(readOnly = true)
    public JobResponse get(Long id) {
        ReconciliationJob job = jobRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Job 을 찾을 수 없습니다: " + id));
        return JobResponse.from(job, null, false);
    }

    @Transactional(readOnly = true)
    public List<JobResponse> list() {
        return list(false);
    }

    /** 기본은 대체된(SUPERSEDED) Job 을 빼고 보여 준다 */
    @Transactional(readOnly = true)
    public List<JobResponse> list(boolean includeSuperseded) {
        List<ReconciliationJob> jobs = includeSuperseded
                ? jobRepository.findTop50ByOrderByIdDesc()
                : jobRepository.findTop50ByStatusNotOrderByIdDesc(JobStatus.SUPERSEDED);
        return jobs.stream().map(j -> JobResponse.from(j, null, false)).toList();
    }

    /** 삭제 API 전용 (#80). 실수를 막기 위해 confirm 에 같은 Job id 를 받아야 한다. */
    @Transactional
    public void delete(Long id, Long confirm) {
        if (!id.equals(confirm)) {
            throw new BadRequestException("삭제하려면 confirm=" + id + " 를 함께 보내야 합니다");
        }
        ReconciliationJob job = jobRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Job 을 찾을 수 없습니다: " + id));
        if (job.getStatus() == JobStatus.PENDING || job.getStatus() == JobStatus.RUNNING) {
            throw new ConflictException("실행 중인 Job 은 삭제할 수 없습니다: " + id);
        }
        jobRepository.findAllBySupersededByJobId(id).forEach(j -> j.supersededBy(null));
        jobRepository.flush();
        log.warn("Job #{} 와 불일치·처리 이력을 삭제합니다", id);
        jobCleanup.deleteJob(id);
    }

    private MatchingStrategy resolveStrategy(String requested) {
        String name = (requested == null || requested.isBlank()) ? ExactMatchStrategy.NAME : requested.trim();
        try {
            return MatchingStrategies.of(name);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
    }

    private Period resolvePeriod(String from, String to) {
        boolean noFrom = from == null || from.isBlank();
        boolean noTo = to == null || to.isBlank();
        if (noFrom && noTo) {
            return null;
        }
        if (noFrom || noTo) {
            throw new BadRequestException("periodFrom, periodTo 는 함께 지정해야 합니다");
        }
        Period period;
        try {
            period = new Period(LocalDate.parse(from.trim()), LocalDate.parse(to.trim()));
        } catch (DateTimeParseException e) {
            throw new BadRequestException("기간은 yyyy-MM-dd 형식이어야 합니다: " + from + " ~ " + to);
        }
        if (period.from().isAfter(period.to())) {
            throw new BadRequestException("periodFrom 이 periodTo 보다 늦습니다: " + period);
        }
        return period;
    }

    private ExecutionMode resolveMode(String requested) {
        String name = (requested == null || requested.isBlank()) ? defaultMode : requested;
        ExecutionMode mode;
        try {
            mode = ExecutionMode.valueOf(name.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("mode 는 IN_MEMORY 또는 CHUNKED 여야 합니다: " + name);
        }
        if (mode == ExecutionMode.CHUNKED && !rowLoader.supportsHashPartition()) {
            throw new BadRequestException("CHUNKED 모드는 CRC32() 를 지원하는 MySQL/MariaDB 에서만 사용할 수 있습니다");
        }
        return mode;
    }

    private UploadBatch requireBatch(Long id, UploadType expected) {
        UploadBatch batch = batchRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("업로드 배치를 찾을 수 없습니다: " + id));
        if (batch.getType() != expected) {
            throw new BadRequestException("배치 #" + id + " 는 " + batch.getType() + " 입니다. "
                    + expected + " 배치가 필요합니다");
        }
        if (batch.getPurgedAt() != null) {
            throw new ConflictException("배치 #" + id + " 는 원천 데이터가 보존 기간이 지나 정리되었습니다");
        }
        return batch;
    }

    /** 청크를 돌며 누적하는 합계 */
    private static final class Totals {
        long loadNs, compareNs, saveNs;
        int totalA, totalB, excludedA, excludedB, missingInA, missingInB, duplicate, valueDiff;
        int outOfPeriodA, outOfPeriodB;

        JobSummary toSummary() {
            return new JobSummary(totalA, totalB, excludedA, excludedB, missingInA, missingInB, duplicate, valueDiff,
                    outOfPeriodA, outOfPeriodB);
        }
    }
}
