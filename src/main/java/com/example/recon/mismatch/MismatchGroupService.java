package com.example.recon.mismatch;

import com.example.recon.ai.AiClient;
import com.example.recon.ai.AiUnavailableException;
import com.example.recon.common.exception.NotFoundException;
import com.example.recon.job.ReconciliationJobRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 원인 패턴 묶기. (#70, ADR-009)
 * 1단계(규칙): OPEN 불일치를 MismatchGroupKey 로 묶는다. 모든 불일치는 정확히 한 그룹에 들어간다.
 * 2단계(AI): 그룹마다 대표 샘플만 보내 이름을 받는다. 처리(일괄 상태 변경)는 사람이 기존 API 로 한다.
 */
@Service
@RequiredArgsConstructor
public class MismatchGroupService {

    static final int SAMPLES_PER_GROUP = 5;
    static final int MAX_AI_GROUPS = 30;

    private final AiClient aiClient;
    private final JdbcTemplate jdbc;
    private final ReconciliationJobRepository jobRepository;
    private final MismatchGroupLabelRepository labelRepository;

    public boolean isEnabled() {
        return aiClient.isEnabled();
    }

    @Transactional(readOnly = true)
    public MismatchGroupsResponse groups(Long jobId) {
        List<Acc> groups = compute(jobId);
        Map<String, MismatchGroupLabel> labels = labelRepository.findByJobId(jobId).stream()
                .collect(Collectors.toMap(MismatchGroupLabel::getGroupKey, Function.identity()));
        List<MismatchGroupResponse> result = new ArrayList<>();
        int total = 0;
        for (Acc g : groups) {
            MismatchGroupLabel l = labels.get(g.key.key());
            result.add(new MismatchGroupResponse(g.key.key(), g.key.label(), g.type, g.count, List.copyOf(g.sampleIds),
                    l == null ? "" : l.getName(), l == null ? "" : l.getDescription(),
                    l == null ? null : l.getRecommendation()));
            total += g.count;
        }
        return new MismatchGroupsResponse(jobId, total, result);
    }

    /** 그룹에 AI 이름을 붙인다. 모든 그룹에 이름이 있으면 refresh 일 때만 다시 부른다. */
    public MismatchGroupsResponse label(Long jobId, boolean refresh) {
        List<Acc> groups = compute(jobId);
        Set<String> labeled = labelRepository.findByJobId(jobId).stream()
                .map(MismatchGroupLabel::getGroupKey).collect(Collectors.toSet());
        List<Acc> targets = groups.stream()
                .filter(g -> refresh || !labeled.contains(g.key.key()))
                .limit(MAX_AI_GROUPS)
                .toList();
        if (targets.isEmpty()) {
            return groups(jobId);
        }
        if (!aiClient.isEnabled()) {
            throw new AiUnavailableException();
        }

        List<MismatchGroupPrompt.Group> input = targets.stream()
                .map(g -> new MismatchGroupPrompt.Group(g.key.key(), g.key.label(), g.count, g.sampleDiffs))
                .toList();
        GroupLabelResult result = aiClient.ask(MismatchGroupPrompt.SYSTEM, MismatchGroupPrompt.user(input),
                GroupLabelResult.class);

        Set<String> asked = targets.stream().map(g -> g.key.key()).collect(Collectors.toSet());
        Set<String> saved = new HashSet<>();
        if (result != null && result.groups() != null) {
            for (GroupLabelResult.Label label : result.groups()) {
                // 요청하지 않은 키(AI 가 만든 그룹)와 같은 키의 중복 답은 버린다
                if (label == null || !asked.contains(label.groupKey()) || !saved.add(label.groupKey())) {
                    continue;
                }
                saveLabel(jobId, label);
            }
        }
        return groups(jobId);
    }

    private void saveLabel(Long jobId, GroupLabelResult.Label label) {
        MismatchGroupLabel entity = labelRepository.findByJobId(jobId).stream()
                .filter(l -> l.getGroupKey().equals(label.groupKey()))
                .findFirst()
                .map(existing -> {
                    existing.apply(label);
                    return existing;
                })
                .orElseGet(() -> new MismatchGroupLabel(jobId, label.groupKey(), label));
        labelRepository.save(entity);
    }

    /** 그룹의 OPEN 불일치 id. 일괄 변경 한도까지만 준다. */
    @Transactional(readOnly = true)
    public MismatchGroupIdsResponse ids(Long jobId, String key) {
        requireJob(jobId);
        List<Long> all = new ArrayList<>();
        scan(jobId, (id, type, diff) -> {
            if (MismatchGroupKey.of(type, diff).key().equals(key)) {
                all.add(id);
            }
        });
        if (all.isEmpty()) {
            throw new NotFoundException("OPEN 불일치가 있는 그룹이 아닙니다: " + key);
        }
        int limit = MismatchStatusService.MAX_BULK;
        boolean truncated = all.size() > limit;
        return new MismatchGroupIdsResponse(key, all.size(), truncated ? all.subList(0, limit) : all, truncated);
    }

    private List<Acc> compute(Long jobId) {
        requireJob(jobId);
        Map<String, Acc> map = new LinkedHashMap<>();
        scan(jobId, (id, type, diff) -> {
            MismatchGroupKey key = MismatchGroupKey.of(type, diff);
            Acc acc = map.computeIfAbsent(key.key(), k -> new Acc(key, type));
            acc.count++;
            if (acc.sampleIds.size() < SAMPLES_PER_GROUP) {
                acc.sampleIds.add(id);
                acc.sampleDiffs.add(diff);
            }
        });
        List<Acc> list = new ArrayList<>(map.values());
        list.sort(Comparator.comparingInt((Acc a) -> a.count).reversed().thenComparing(a -> a.key.key()));
        return list;
    }

    private void scan(Long jobId, RowVisitor visitor) {
        jdbc.query("SELECT id, type, diff_detail FROM mismatch WHERE job_id = ? AND status = 'OPEN' AND tentative = FALSE ORDER BY id",
                (RowCallbackHandler) rs -> visitor.visit(rs.getLong(1), MismatchType.valueOf(rs.getString(2)),
                        rs.getString(3)),
                jobId);
    }

    private void requireJob(Long jobId) {
        if (jobId == null || !jobRepository.existsById(jobId)) {
            throw new NotFoundException("Job 을 찾을 수 없습니다: " + jobId);
        }
    }

    private interface RowVisitor {
        void visit(long id, MismatchType type, String diff);
    }

    private static final class Acc {
        final MismatchGroupKey key;
        final MismatchType type;
        int count;
        final List<Long> sampleIds = new ArrayList<>();
        final List<String> sampleDiffs = new ArrayList<>();

        Acc(MismatchGroupKey key, MismatchType type) {
            this.key = key;
            this.type = type;
        }
    }
}
