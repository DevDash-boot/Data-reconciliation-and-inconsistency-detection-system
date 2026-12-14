package com.example.recon.upload;

import com.example.recon.common.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/uploads")
@RequiredArgsConstructor
public class UploadController {

    private final UploadService uploadService;
    private final UploadBatchRepository batchRepository;
    private final CsvMappingService mappingService;

    /**
     * curl -F type=PAYMENT -F file=@payments.csv localhost:8080/api/uploads
     * 같은 파일(+매핑)을 다시 올리면 적재하지 않고 기존 배치를 200, reused=true 로 돌려준다.
     * 새로 적재하면 201. force=true 면 중복이어도 적재한다 (#79).
     * 헤더가 표준과 다르면 확인한 매핑(표준 → 파일 컬럼, JSON)을 함께 보낸다 (#71):
     * curl -F type=PAYMENT -F file=@pg.csv -F 'mapping={"merchant_uid":"주문번호",...}' localhost:8080/api/uploads
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UploadResult> upload(@RequestParam("type") String type,
                                               @RequestParam("file") MultipartFile file,
                                               @RequestParam(value = "mapping", required = false) String mapping,
                                               @RequestParam(value = "force", defaultValue = "false") boolean force)
            throws IOException {
        if (file.isEmpty()) {
            throw new BadRequestException("빈 파일입니다");
        }
        UploadResult result = uploadService.upload(parseType(type), file.getOriginalFilename(), file.getInputStream(),
                parseMapping(mapping), force);
        return ResponseEntity.status(result.reused() ? HttpStatus.OK : HttpStatus.CREATED).body(result);
    }

    /** 헤더가 표준과 다른 CSV 의 컬럼 매핑 제안. 적재는 하지 않는다. (#71) */
    @PostMapping(value = "/mapping-suggestion", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public CsvMappingSuggestion suggestMapping(@RequestParam("type") String type,
                                               @RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new BadRequestException("빈 파일입니다");
        }
        return mappingService.suggest(parseType(type), file.getInputStream());
    }

    private static Map<String, String> parseMapping(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            Map<String, String> map = MAPPING_JSON.readValue(json, new TypeReference<LinkedHashMap<String, String>>() {
            });
            if (map.isEmpty()) {
                throw new BadRequestException("mapping 이 비어 있습니다");
            }
            return map;
        } catch (JacksonException e) {
            throw new BadRequestException("mapping 은 {\"표준 컬럼\":\"파일 컬럼\"} 형식의 JSON 이어야 합니다");
        }
    }

    private static final JsonMapper MAPPING_JSON = JsonMapper.builder().build();

    /** 최신 것부터 limit 건. 배치가 쌓여도 응답이 커지지 않게 상한을 둔다. (#116) */
    @GetMapping
    public List<UploadBatchResponse> list(@RequestParam(value = "limit", defaultValue = "200") int limit) {
        if (limit < 1 || limit > 1000) {
            throw new BadRequestException("limit 은 1 ~ 1000 이어야 합니다: " + limit);
        }
        return batchRepository.findAll(PageRequest.of(0, limit, Sort.by(Sort.Direction.DESC, "id")))
                .getContent().stream().map(UploadBatchResponse::from).toList();
    }

    private UploadType parseType(String type) {
        try {
            return UploadType.valueOf(type.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("type 은 PAYMENT 또는 ORDER 여야 합니다: " + type);
        }
    }
}
