package com.example.recon.mismatch;

import java.time.LocalDateTime;

/** AI 원인 분석 응답. aiGenerated 는 화면·API 사용자에게 "AI 추정" 임을 알리기 위해 항상 true. */
public record MismatchAnalysisResponse(Long mismatchId, String cause, String evidence,
                                       AiRecommendation recommendation, AiConfidence confidence,
                                       String analyzedBy, LocalDateTime analyzedAt, boolean aiGenerated) {

    public static MismatchAnalysisResponse from(MismatchAiAnalysis a) {
        return new MismatchAnalysisResponse(a.getMismatchId(), a.getCause(), a.getEvidence(),
                a.getRecommendation(), a.getConfidence(), a.getAnalyzedBy(), a.getAnalyzedAt(), true);
    }
}
