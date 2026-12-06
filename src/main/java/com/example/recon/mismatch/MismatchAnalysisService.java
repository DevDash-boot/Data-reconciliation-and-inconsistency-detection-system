package com.example.recon.mismatch;

import com.example.recon.ai.AiClient;
import com.example.recon.ai.AiUnavailableException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * 불일치 AI 원인 분석. (#67, ADR-009)
 * - 결과는 저장(캐시)해 두고, refresh 일 때만 AI 를 다시 부른다.
 * - AI 호출은 수 초 걸릴 수 있어 트랜잭션 밖에서 한다. (조회·저장은 각 리포지토리 호출의 트랜잭션)
 * - 상태는 바꾸지 않는다. 권장 처리는 제안일 뿐이고, 변경은 사람이 기존 API 로 한다.
 */
@Service
@RequiredArgsConstructor
public class MismatchAnalysisService {

    private final AiClient aiClient;
    private final MismatchQueryService queryService;
    private final MismatchStatusService statusService;
    private final MismatchAiAnalysisRepository analysisRepository;

    public boolean isEnabled() {
        return aiClient.isEnabled();
    }

    /** 저장된 분석 결과. 불일치가 없으면 NotFoundException, 분석 전이면 empty. */
    public Optional<MismatchAnalysisResponse> find(Long mismatchId) {
        queryService.get(mismatchId);
        return analysisRepository.findByMismatchId(mismatchId).map(MismatchAnalysisResponse::from);
    }

    public MismatchAnalysisResponse analyze(Long mismatchId, boolean refresh, String actor) {
        MismatchResponse mismatch = queryService.get(mismatchId);
        Optional<MismatchAiAnalysis> saved = analysisRepository.findByMismatchId(mismatchId);
        if (saved.isPresent() && !refresh) {
            return MismatchAnalysisResponse.from(saved.get());
        }
        if (!aiClient.isEnabled()) {
            throw new AiUnavailableException();
        }

        List<StatusHistoryResponse> history = statusService.history(mismatchId);
        MismatchAnalysisResult result = aiClient.ask(MismatchAnalysisPrompt.SYSTEM,
                MismatchAnalysisPrompt.user(mismatch, history), MismatchAnalysisResult.class);

        String by = actor == null || actor.isBlank() ? "system" : actor;
        return MismatchAnalysisResponse.from(save(mismatchId, result, by));
    }

    private MismatchAiAnalysis save(Long mismatchId, MismatchAnalysisResult result, String by) {
        MismatchAiAnalysis entity = analysisRepository.findByMismatchId(mismatchId)
                .map(existing -> {
                    existing.apply(result, by);
                    return existing;
                })
                .orElseGet(() -> new MismatchAiAnalysis(mismatchId, result, by));
        try {
            return analysisRepository.save(entity);
        } catch (DataIntegrityViolationException e) {
            // 같은 불일치를 동시에 처음 분석한 경우: 먼저 저장된 쪽을 쓴다
            return analysisRepository.findByMismatchId(mismatchId).orElseThrow(() -> e);
        }
    }
}
