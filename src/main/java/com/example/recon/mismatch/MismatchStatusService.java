package com.example.recon.mismatch;

import com.example.recon.common.exception.BadRequestException;
import com.example.recon.common.exception.ConflictException;
import com.example.recon.common.exception.NotFoundException;
import com.example.recon.job.JobStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 불일치 처리 상태 변경. 모든 변경은 이력(mismatch_status_history)에 남는다. */
@Service
@RequiredArgsConstructor
public class MismatchStatusService {

    public static final int MAX_BULK = 1000;
    private static final int MAX_MEMO = 500;

    private final MismatchRepository mismatchRepository;
    private final MismatchStatusHistoryRepository historyRepository;

    @Transactional
    public MismatchResponse change(Long id, String status, String memo, String actor) {
        return change(id, status, memo, null, actor);
    }

    @Transactional
    public MismatchResponse change(Long id, String status, String memo, String reasonCode, String actor) {
        MismatchStatus to = parseTarget(status);
        validateMemo(memo);
        MismatchReason reason = parseReason(to, reasonCode, memo);
        Mismatch m = mismatchRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("불일치를 찾을 수 없습니다: " + id));
        requireCurrent(m);
        apply(m, to, memo, reason, actorOrDefault(actor));
        return MismatchResponse.from(m);
    }

    /** 일괄 변경. 전부 성공하거나 전부 실패한다 (하나라도 규칙에 어긋나면 아무것도 바꾸지 않는다). */
    @Transactional
    public List<MismatchResponse> changeBulk(List<Long> ids, String status, String memo, String actor) {
        return changeBulk(ids, status, memo, null, actor);
    }

    @Transactional
    public List<MismatchResponse> changeBulk(List<Long> ids, String status, String memo, String reasonCode,
                                             String actor) {
        if (ids == null || ids.isEmpty()) {
            throw new BadRequestException("ids 가 비어 있습니다");
        }
        Set<Long> distinct = new LinkedHashSet<>(ids);
        if (distinct.size() > MAX_BULK) {
            throw new BadRequestException("한 번에 최대 " + MAX_BULK + "건까지 변경할 수 있습니다");
        }
        MismatchStatus to = parseTarget(status);
        validateMemo(memo);
        MismatchReason reason = parseReason(to, reasonCode, memo);

        List<Mismatch> found = mismatchRepository.findAllById(distinct);
        if (found.size() != distinct.size()) {
            Set<Long> missing = new LinkedHashSet<>(distinct);
            found.forEach(m -> missing.remove(m.getId()));
            throw new NotFoundException("불일치를 찾을 수 없습니다: " + missing);
        }
        for (Mismatch m : found) {   // 먼저 전부 검증
            requireCurrent(m);
            if (!m.getStatus().canTransitionTo(to)) {
                throw new BadRequestException("#" + m.getId() + " 는 " + m.getStatus() + " -> " + to
                        + " 로 변경할 수 없습니다. 일괄 변경이 취소되었습니다");
            }
        }
        String by = actorOrDefault(actor);
        List<MismatchResponse> result = new ArrayList<>();
        for (Mismatch m : found) {
            apply(m, to, memo, reason, by);
            result.add(MismatchResponse.from(m));
        }
        return result;
    }

    /**
     * 재실행한 Job 이 기존 Job 의 처리 상태를 이어받는다. (#80)
     * 같은 키·같은 유형만 이어받고, 유형이 바뀌었거나 새로 생긴 키는 OPEN 으로 둔다.
     * 호출하는 쪽의 트랜잭션에 참여한다.
     */
    @Transactional
    public int inherit(Long previousJobId, Long newJobId) {
        return inherit(previousJobId, newJobId, "Job #" + previousJobId + " 재실행에서 이어받음");
    }

    /** 이미 처리됐거나 이력이 있는 불일치(사람이 다시 연 건 포함)는 건드리지 않아 몇 번 불러도 같다. */
    @Transactional
    public int inherit(Long previousJobId, Long newJobId, String memo) {
        Map<String, Mismatch> handled = mismatchRepository
                .findByJobIdAndStatusNot(previousJobId, MismatchStatus.OPEN).stream()
                .collect(Collectors.toMap(Mismatch::getMatchKey, Function.identity()));
        List<String> keys = new ArrayList<>(handled.keySet());
        int inherited = 0;
        for (int from = 0; from < keys.size(); from += MAX_BULK) {
            List<String> chunk = keys.subList(from, Math.min(from + MAX_BULK, keys.size()));
            for (Mismatch m : mismatchRepository.findByJobIdAndMatchKeyIn(newJobId, chunk)) {
                Mismatch previous = handled.get(m.getMatchKey());
                if (previous == null || previous.getType() != m.getType()
                        || m.getStatus() != MismatchStatus.OPEN || historyRepository.existsByMismatchId(m.getId())) {
                    continue;
                }
                MismatchStatus before = m.getStatus();
                m.inheritFrom(previous);
                historyRepository.save(MismatchStatusHistory.builder()
                        .mismatchId(m.getId()).fromStatus(before).toStatus(m.getStatus())
                        .changedBy("system").actorType(ActorType.SYSTEM)
                        .memo(memo).reason(previous.getReason())
                        .build());
                inherited++;
            }
        }
        return inherited;
    }

    /**
     * 직전 Job 의 OPEN 불일치 중 이번 Job 에 같은 키가 없는 것을 RESOLVED 로 닫는다. (#84)
     * 호출하는 쪽의 트랜잭션에 참여하므로 중간에 실패하면 하나도 바뀌지 않는다.
     */
    @Transactional
    public int resolveGone(Long previousJobId, Long currentJobId) {
        Set<String> present = mismatchRepository.findByJobId(currentJobId).stream()
                .map(Mismatch::getMatchKey).collect(Collectors.toSet());
        int resolved = 0;
        for (Mismatch m : mismatchRepository.findByJobIdAndStatusNot(previousJobId, MismatchStatus.RESOLVED)) {
            if (m.getStatus() != MismatchStatus.OPEN || present.contains(m.getMatchKey())) {
                continue;
            }
            // 자동 해소한 것을 사람이 다시 열었으면 건드리지 않는다 (몇 번 불러도 같게)
            if (historyRepository.existsByMismatchIdAndActorTypeAndToStatus(
                    m.getId(), ActorType.SYSTEM, MismatchStatus.RESOLVED)) {
                continue;
            }
            String memo = "Job #" + currentJobId + " 에서 해소";
            m.changeStatus(MismatchStatus.RESOLVED, "system:auto", memo, null);
            historyRepository.save(MismatchStatusHistory.builder()
                    .mismatchId(m.getId()).fromStatus(MismatchStatus.OPEN).toStatus(MismatchStatus.RESOLVED)
                    .changedBy("system:auto").actorType(ActorType.SYSTEM).memo(memo)
                    .build());
            resolved++;
        }
        return resolved;
    }

    /** 같은 키가 직전 Job 에도 있었으면 처음 발견한 Job 을 이어 적고, 없으면 이번 Job 을 적는다. (#84) */
    @Transactional
    public void markFirstSeen(Long previousJobId, Long currentJobId) {
        Map<String, Mismatch> before = previousJobId == null ? Map.of()
                : mismatchRepository.findByJobId(previousJobId).stream()
                .collect(Collectors.toMap(Mismatch::getMatchKey, Function.identity()));
        for (Mismatch m : mismatchRepository.findByJobId(currentJobId)) {
            Mismatch p = before.get(m.getMatchKey());
            if (p != null) {
                m.firstSeenIn(p.getFirstSeenJobId() == null ? previousJobId : p.getFirstSeenJobId());
            } else if (m.getFirstSeenJobId() == null) {   // 재실행에서 이어받은 값은 남긴다
                m.firstSeenIn(currentJobId);
            }
        }
    }

    /** 대체된 Job 의 불일치를 바꾸면 새 Job 에 반영되지 않으므로 막는다. */
    private static void requireCurrent(Mismatch m) {
        if (m.getJob().getStatus() == JobStatus.SUPERSEDED) {
            throw new ConflictException("#" + m.getId() + " 는 재실행으로 대체된 Job #" + m.getJob().getId()
                    + " 의 불일치라 변경할 수 없습니다");
        }
    }

    @Transactional(readOnly = true)
    public List<StatusHistoryResponse> history(Long mismatchId) {
        if (!mismatchRepository.existsById(mismatchId)) {
            throw new NotFoundException("불일치를 찾을 수 없습니다: " + mismatchId);
        }
        return historyRepository.findByMismatchIdOrderByIdAsc(mismatchId)
                .stream().map(StatusHistoryResponse::from).toList();
    }

    private void apply(Mismatch m, MismatchStatus to, String memo, MismatchReason reason, String actor) {
        MismatchStatus from = m.getStatus();
        if (!from.canTransitionTo(to)) {
            throw new BadRequestException("#" + m.getId() + " 는 " + from + " -> " + to + " 로 변경할 수 없습니다");
        }
        m.changeStatus(to, actor, memo, reason);
        historyRepository.save(MismatchStatusHistory.builder()
                .mismatchId(m.getId()).fromStatus(from).toStatus(to).changedBy(actor).memo(memo).reason(reason).build());
    }

    private MismatchStatus parseTarget(String status) {
        MismatchStatus to = MismatchQueryService.parseEnum(MismatchStatus.class, status);
        if (to == null) {
            throw new BadRequestException("status 가 필요합니다 (OPEN / RESOLVED / IGNORED)");
        }
        return to;
    }

    /** IGNORED 는 사유 필수, OTHER 는 메모도 필수. OPEN 으로 되돌릴 때는 사유를 남기지 않는다. (#81) */
    private MismatchReason parseReason(MismatchStatus to, String code, String memo) {
        if (to == MismatchStatus.OPEN) {
            return null;
        }
        MismatchReason reason = MismatchQueryService.parseEnum(MismatchReason.class, code);
        if (to == MismatchStatus.IGNORED && reason == null) {
            throw new BadRequestException("IGNORED 로 바꾸려면 reason 이 필요합니다: "
                    + Arrays.toString(MismatchReason.values()));
        }
        if (reason == MismatchReason.OTHER && (memo == null || memo.isBlank())) {
            throw new BadRequestException("reason=OTHER 면 memo 가 필요합니다");
        }
        return reason;
    }

    private void validateMemo(String memo) {
        if (memo != null && memo.length() > MAX_MEMO) {
            throw new BadRequestException("memo 는 " + MAX_MEMO + "자 이하여야 합니다");
        }
    }

    private String actorOrDefault(String actor) {
        return (actor == null || actor.isBlank()) ? "anonymous" : actor;
    }
}
