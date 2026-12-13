package com.example.recon.web;

import com.example.recon.job.JobResponse;
import com.example.recon.job.ReconciliationJobService;
import com.example.recon.matching.MatchingStrategies;
import com.example.recon.upload.UploadBatch;
import com.example.recon.upload.UploadBatchRepository;
import com.example.recon.upload.UploadType;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 운영 화면 (#98): 업로드·대조 실행, Job 이력. 동작은 화면의 스크립트가 기존 /api 를 부른다.
 * JMustache 는 null 값에서 예외가 날 수 있어 빈 문자열로 채워 넘긴다.
 */
@Controller
@RequiredArgsConstructor
public class OperationViewController {

    private static final int RECENT_BATCHES = 50;

    private final UploadBatchRepository batchRepository;
    private final ReconciliationJobService jobService;

    /** ADMIN 전용 (SecurityConfig) */
    @GetMapping("/upload")
    public String upload(Model model) {
        List<UploadBatch> batches = batchRepository
                .findAll(PageRequest.of(0, RECENT_BATCHES, Sort.by(Sort.Direction.DESC, "id"))).getContent();
        model.addAttribute("batches", batches.stream().map(OperationViewController::batchRow).toList());
        model.addAttribute("hasBatches", !batches.isEmpty());
        model.addAttribute("paymentBatches", of(batches, UploadType.PAYMENT));
        model.addAttribute("orderBatches", of(batches, UploadType.ORDER));
        model.addAttribute("strategies", MatchingStrategies.names());
        return "upload";
    }

    @GetMapping("/jobs")
    public String jobs(@RequestParam(defaultValue = "false") boolean includeSuperseded, Model model) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (JobResponse j : jobService.list(includeSuperseded)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", j.id());
            row.put("status", j.status());
            row.put("badge", badge(j.status()));
            row.put("strategy", j.strategy());
            row.put("period", j.periodFrom() == null ? "전체" : j.periodFrom() + " ~ " + j.periodTo()
                    + (j.graceMinutes() > 0 ? " (유예 " + j.graceMinutes() + "분)" : ""));
            row.put("batches", "#" + j.paymentBatchId() + " / #" + j.orderBatchId());
            row.put("startedAt", j.startedAt() == null ? "" : String.valueOf(j.startedAt())
                    .replace('T', ' ').replaceAll("\\.\\d+$", ""));
            row.put("totalA", j.totalA());
            row.put("totalB", j.totalB());
            row.put("missingInA", j.missingInA());
            row.put("missingInB", j.missingInB());
            row.put("duplicate", j.duplicate());
            row.put("valueDiff", j.valueDiff());
            row.put("error", j.errorMessage() == null ? "" : j.errorMessage());
            rows.add(row);
        }
        model.addAttribute("rows", rows);
        model.addAttribute("hasRows", !rows.isEmpty());
        model.addAttribute("includeSuperseded", includeSuperseded);
        return "jobs";
    }

    private static List<Map<String, Object>> of(List<UploadBatch> batches, UploadType type) {
        // 원천 행을 정리한 배치(#87)는 대조할 수 없으므로 고를 수 없게 한다
        return batches.stream().filter(b -> b.getType() == type && b.getPurgedAt() == null).map(OperationViewController::batchRow).toList();
    }

    private static Map<String, Object> batchRow(UploadBatch b) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", b.getId());
        row.put("type", b.getType().name());
        row.put("fileName", b.getFileName());
        row.put("validRows", b.getValidRows());
        row.put("errorRows", b.getErrorRows());
        row.put("origin", b.getOrigin());
        row.put("purged", b.getPurgedAt() != null);
        row.put("createdAt", String.valueOf(b.getCreatedAt()).replace('T', ' ').replaceAll("\\.\\d+$", ""));
        return row;
    }

    private static String badge(String status) {
        return switch (status) {
            case "SUCCESS" -> "success";
            case "FAILED" -> "danger";
            case "RUNNING", "PENDING" -> "primary";
            default -> "secondary";
        };
    }
}
