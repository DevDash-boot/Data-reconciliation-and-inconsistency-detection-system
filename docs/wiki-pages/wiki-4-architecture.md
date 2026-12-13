# 4. 아키텍처 (최종본)

## 전체 흐름
```
CSV ─▶ [upload] 파싱·검증 ─▶ upload_batch + source_payment / source_order
                                   │
          POST /api/jobs ─▶ ReconciliationJobService
                                   │  범위 규칙(ScopeRules) → ReconciliationEngine(MatchingStrategy)
                                   │  IN_MEMORY / CHUNKED (CRC32 파티션)
                                   ▼
                             mismatch + job 요약
                                   │
              조회·상태 변경(이력) ─▶ 대시보드 ─▶ 화면 / API
```

## 패키지 구조
```
com.example.recon
├─ upload       CsvParser, CsvTable, *CsvMapper, UploadService(JDBC batch), 컬럼 매핑 제안
├─ source       SourcePayment, SourceOrder, SourceRowWriter
├─ ingest       SourceFetcher(PortOne, 주문 폴더), IngestService        (#85)
├─ matching     Row, ScopeRules, MatchingStrategy(Exact/AmountOnly/Net), ReconciliationEngine,
│               GraceWindow, HashPartitioner                          ← 순수 Java
├─ job          ReconciliationJobService, RowLoader, CarryOverService, JobRecovery, ReconciliationScheduler
├─ schedule     DailyReconService, ScheduledRunStore                    (#86)
├─ mismatch     상태 전이, 조회(Criteria), CSV 내보내기, 패턴 묶기, AI 분석, 화면
├─ retention    SourceRetentionService                                  (#87)
├─ notification 알림 규칙, Slack/메일/로그                               (#82)
├─ metrics      ReconMetrics                                            (#82)
├─ ai           AiClient (Ollama, Claude, 꺼짐)                          (#67, #72)
├─ dashboard    집계, AI 요약, 화면
├─ web          업로드·실행, Job 이력 화면                               (#98)
├─ user, auth   계정, 로그인·가입
├─ generator    정답 포함 샘플 데이터
├─ perf         PerfRunner (perf 프로파일 전용)
└─ common       예외, 보안·시간 설정, 페이지 응답
```

## 설계 원칙
- **핵심 로직은 순수 Java**: 대조 엔진/범위 규칙/CSV 파서/해시 분할은 Spring, JPA 없이 단위 테스트한다.
- **정답이 있는 테스트**: 생성기가 기대 건수와 기대 불일치 키 목록을 함께 만들고, 엔진 결과와 한 건도 다르지 않은지 검증한다.
- **정확성 먼저, 그 다음 성능**: baseline 을 만들고 측정한 뒤 개선한다. 개선 전후 모두 expected 와 일치해야 한다.

## 주요 컴포넌트
| 컴포넌트 | 책임 |
|---|---|
| CsvTable | 헤더 검증, 행 단위 오류 수집, 값 변환 |
| ScopeRules | 대조 범위 판정, A 상태 정규화 |
| ReconciliationEngine | 그룹핑 → 우선순위 규칙 → 유형 분류 (키 순서 정렬 결과) |
| MatchingStrategy | 키가 같은 한 쌍의 비교 규칙 |
| ReconciliationJobService | Job 생성/실행/실패 처리 (트랜잭션 3단계), 멱등성 |
| RowLoader | 대조에 필요한 컬럼(키, 금액, 상태, 취소액, 시각)만 JDBC 로 읽기, 해시 파티션 조회 |
| MismatchBatchWriter, SourceRowWriter | JDBC batch INSERT |

## 트랜잭션 구조 (Job 실행)
1. Job 생성(RUNNING) → **커밋** (실패해도 기록이 남는다)
2. 대조 + 불일치 저장 → **한 트랜잭션** (실패하면 부분 저장 없이 롤백)
3. 실패 시 **별도 트랜잭션**에서 FAILED 기록

## 환경 구성
- 로컬: Docker Compose (MySQL 8.0), 설정은 `.env` → `application.yml`
- 테스트: H2 (MySQL 모드), `application-test.yaml`
- 성능 측정: `perf` 프로파일 + PerfRunner

## 실무 적용(M6) 흐름 (#76~#87 구현됨)
상세는 [실무 적용 로드맵](../design-production-roadmap.md), 결정은 ADR-011 ~ 014.
```
[ingest] SourceFetcher (PortOne API / 주문 폴더) ─┐
CSV 업로드 ───────────────────────────────────────┴▶ 같은 검증·적재 경로 (content_hash 로 중복 방지)
                                   │
 [schedule] 매일 어제 날짜 ─▶ Job(기간 + 유예, 전략 EXACT|NET)
                                   │  넓게 읽고 → 대표 시각이 기간 안인 키만 보고, 경계 근처 MISSING 은 tentative
                                   ▼
                             mismatch + job 요약
                                   │ JobSucceededEvent (AFTER_COMMIT)
                    ┌──────────────┴──────────────┐
                    ▼                             ▼
     같은 scope 직전 Job 과 비교            [notify] 알림 규칙
     (자동 해소·처리 이어받기, 이력)         (Slack / 메일)
```
| 패키지 (M6) | 책임 |
|---|---|
| `ingest` (구현됨, #85) | `SourceFetcher`(`PortOnePaymentFetcher`, `DropFolderFetcher`), `IngestService`(완전성 검증), `POST /api/ingest`. 결과는 업로드와 같은 적재 경로를 탄다 |
| `schedule` (구현됨, #86) | `DailyReconService`(수집 → 기간 Job → 재확인), `ScheduledRunStore`(날짜별 실행권), `GET /api/scheduled-runs` |
| `retention` (구현됨, #87) | `SourceRetentionService`: 보존 기간이 지난 원천 행만 삭제, `retention_run` 으로 하루 한 서버 |
| `web` (구현됨, #98) | 운영 화면(`/upload`, `/jobs`). 동작은 기존 `/api/**` 를 부른다 |
| `notify` (구현됨, #82) | `Notifier`(Slack/메일/로그), 알림 규칙 `JOB_FAILED`·`MISMATCH_SPIKE`·`AMOUNT_GAP`, `notification_log UNIQUE(rule, job_id)`. 이벤트는 커밋 뒤 비동기로 받아 전송 실패가 Job 결과에 영향을 주지 않는다. 지표는 `metrics` 패키지의 `recon.job.duration`·`recon.job.mismatches`·`recon.mismatch.open`·`recon.ingest.rows`. `/actuator/prometheus` 는 `PROMETHEUS_ENABLED=true` 일 때만 열리고 ADMIN 만 접근한다 |
| `mismatch`, `job` (구현됨, #84) | 직전 성공 Job 과의 이어 보기(`CarryOverService`): 자동 해소·이어받기, `firstSeenJobId`, `carry-over` API |
| `matching` (구현됨, #77·#78·#83) | 대조 기간과 날짜 경계 유예(`GraceWindow`), 순액 대조(`NetAmountStrategy`) |
