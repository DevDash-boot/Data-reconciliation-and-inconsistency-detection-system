package com.example.recon.mismatch;

import java.util.List;

/** Job 하나의 OPEN 불일치 그룹 목록. groups 의 count 합은 항상 openTotal 과 같다. (#70) */
public record MismatchGroupsResponse(Long jobId, int openTotal, List<MismatchGroupResponse> groups) {
}
