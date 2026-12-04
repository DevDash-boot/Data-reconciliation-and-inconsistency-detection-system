package com.example.recon.mismatch;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 원인 패턴 묶기 API. (#70)
 * - GET  /api/jobs/{id}/mismatch-groups            규칙 그룹 + 저장된 AI 이름 (USER)
 * - POST /api/jobs/{id}/mismatch-groups/ai-labels  AI 이름 붙이기 (ADMIN)
 * - GET  /api/jobs/{id}/mismatch-groups/ids?key=   그룹의 OPEN id (일괄 변경용, 최대 1000)
 */
@RestController
@RequestMapping("/api/jobs/{id}/mismatch-groups")
@RequiredArgsConstructor
public class MismatchGroupController {

    private final MismatchGroupService groupService;

    @GetMapping
    public MismatchGroupsResponse groups(@PathVariable Long id) {
        return groupService.groups(id);
    }

    @PostMapping("/ai-labels")
    public MismatchGroupsResponse label(@PathVariable Long id, @RequestParam(defaultValue = "false") boolean refresh) {
        return groupService.label(id, refresh);
    }

    @GetMapping("/ids")
    public MismatchGroupIdsResponse ids(@PathVariable Long id, @RequestParam String key) {
        return groupService.ids(id, key);
    }
}
