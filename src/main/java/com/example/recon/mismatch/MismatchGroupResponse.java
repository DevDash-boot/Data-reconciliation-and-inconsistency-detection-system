package com.example.recon.mismatch;

import java.util.List;

/**
 * 규칙 그룹 하나. count, sampleIds 는 서버가 계산한 값이고, ai* 는 AI 가 붙인 이름이다 (없으면 빈 문자열/null). (#70)
 */
public record MismatchGroupResponse(String key, String ruleLabel, MismatchType type, int count,
                                    List<Long> sampleIds, String aiName, String aiDescription,
                                    AiRecommendation aiRecommendation) {
}
