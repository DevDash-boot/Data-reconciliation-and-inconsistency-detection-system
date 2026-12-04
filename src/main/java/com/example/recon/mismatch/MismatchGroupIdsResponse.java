package com.example.recon.mismatch;

import java.util.List;

/** 그룹의 OPEN 불일치 id. 일괄 상태 변경 한도(1000)까지만 담고, total 이 더 크면 나눠서 처리한다. (#70) */
public record MismatchGroupIdsResponse(String key, int total, List<Long> ids, boolean truncated) {
}
