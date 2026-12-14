# 프로젝트 전체 기록

Recon(결제·주문 데이터 대조 및 불일치 탐지 시스템)의 처음부터 지금까지를 한곳에 모은 문서다.
기준: #111 반영, 2026-12-14. 근거는 GitHub 이슈·PR, git 이력, 저장소 코드다.

| 무엇을 보려면 | 문서 |
|---|---|
| 실행 방법, API, 문제 해결 | [루트 README](../README.md) |
| 설계 결정 (ADR) | [wiki-8-adr](wiki-pages/wiki-8-adr.md) |
| 개요, 도메인 정의, 요구사항, ERD (초기 기록) | [wiki-1](wiki-pages/wiki-1-overview.md), [wiki-2](wiki-pages/wiki-2-domain.md), [wiki-3](wiki-pages/wiki-3-requirements.md), [wiki-5](wiki-pages/wiki-5-erd.md) |
| 아키텍처, 대조 알고리즘 | [wiki-4](wiki-pages/wiki-4-architecture.md), [wiki-6](wiki-pages/wiki-6-algorithm.md) |
| 성능 측정 원자료, 트러블슈팅 | [wiki-7](wiki-pages/wiki-7-performance.md), [wiki-9](wiki-pages/wiki-9-troubleshooting.md) |
| AI 보조 기능 | [wiki-11](wiki-pages/wiki-11-ai.md) |
| 실무 적용(M6) 설계 | [design-production-roadmap](design-production-roadmap.md) |
| 샘플 데이터 옵션 | [DATASETS](DATASETS.md) |
| 직접 실행해 확인 | [수동 테스트 가이드](manual-test/README.md) |
| 알려진 결함 | [코드 리뷰 결과](CODE-REVIEW.md) |

## 1. 한눈에 보기

- 하는 일: PortOne 결제 CSV 와 내부 주문 CSV 를 `merchant_uid = order_no` 로 대조해 `MISSING_IN_A`, `MISSING_IN_B`, `DUPLICATE`, `VALUE_DIFF` 를 찾고 `OPEN → RESOLVED / IGNORED` 로 관리한다.
- 기술: Java 21, Spring Boot 4.1, JPA + JDBC, Spring Security, MySQL 8.0, Flyway, Mustache, Micrometer. 테스트는 H2.
- 진행: M1~M5 완료(#23 문서 마무리만 열림), M6(실무 적용)은 12개 모두 완료. #98(웹 화면)도 완료.
- 테스트: 251개, 실패 0 (`./gradlew test`, 2026-12-14).

### 지켜야 할 불변식

1. 대조 결과는 결정적이다. 생성기 정답(`expected.properties`)과 100% 일치한다.
2. 매칭 키 하나당 불일치는 1건이다 (`DUPLICATE > MISSING_* > VALUE_DIFF`).
3. `IN_MEMORY` 와 `CHUNKED` 의 결과는 같다.
4. 같은 Job 요청은 재사용하고, 동시 실행은 막는다.
5. 상태 변경은 전이 규칙을 따르고 이력을 남긴다. 일괄 변경은 전부 또는 전무.
6. 판정에는 AI 도, 현재 시각도 쓰지 않는다.
7. M6 의 새 동작은 옵트인이다. 기간·유예·`NET` 을 지정하지 않으면 예전과 같이 동작한다.

## 2. 이슈·PR 전체 이력

날짜는 PR 병합일이다.

### M1 기반 구축

| 이슈 | 내용 | PR | 병합일 |
|---|---|---|---|
| #1 | 저장소 초기화, 환경 설정 | #47, #48 | 11-19 |
| #2 | 도메인·대조 시나리오 정의 (GitHub 위키) | - | 11-19 종료 |
| #3 | ERD 설계, JPA 엔티티 5개. 위키 사본 추가 | #24, #49 | 11-10, 11-20 |
| #4 | 정답을 함께 만드는 샘플 데이터 생성기 | #25, #50 | 11-10, 11-20 |
| #5 | CSV 업로드·파싱 (행 단위 오류 수집) | #26 | 11-10 |

### M2 핵심 대조 로직

| 이슈 | 내용 | PR | 병합일 |
|---|---|---|---|
| #6 | 인메모리 대조 엔진 baseline, 힙 사용량 로그 | #27, #51 | 11-10, 11-27 |
| #7 | `MatchingStrategy` (`EXACT`, `AMOUNT_ONLY`) | #28, #52 | 11-10, 11-27 |
| #8 | 불일치 4유형 분류와 우선순위 | #29, #53 | 11-10, 11-27 |
| #9 | 대조 Job API 와 결과 저장, 실패 시 롤백 | #30, #54 | 11-10, 11-27 |
| #10 | 대조 단위 테스트, 상태 null 방어 | #31, #55, #46 | 11-10~11-27 |

### M3 성능·안정성

| 이슈 | 내용 | PR | 병합일 |
|---|---|---|---|
| #11 | 표준 데이터셋(1만/10만/100만) 생성 스크립트 | #32, #56 | 11-10, 11-27 |
| #12 | `PerfRunner` 와 baseline 측정 | #33, #57 | 11-10, 11-27 |
| #13 | 적재·저장 JDBC batch | #34, #58 | 11-10, 11-27 |
| #14 | CRC32 해시 청크 처리 | #35, #59 | 11-10, 11-30 |
| #15 | 인덱스·EXPLAIN 분석 (후보 인덱스는 반영하지 않음) | #36, #60 | 11-10, 11-30 |
| #16 | 멱등성 (`active_key` UNIQUE), 재시작 복구 | #37, #61 | 11-10, 11-30 |
| #17 | 주기 대조 (기본 꺼짐) | #38, #62 | 11-10, 11-30 |

### M4 운영 기능·마무리

| 이슈 | 내용 | PR | 병합일 |
|---|---|---|---|
| #18 | 불일치 조회·필터 API 와 화면, 발견일 필터 | #39, #46, #63 | 11-10~11-30 |
| #19 | 처리 상태 전이, 일괄 변경, 이력 | #40, #64 | 11-10, 11-30 |
| #20 | 대시보드 (Chart.js) | #41 | 11-10 |
| #21 | 로그인, ADMIN/USER 권한, 비로그인 API 401 수정 | #42, #65 | 11-10, 12-01 |
| #22 | 전체 흐름 통합 테스트 | #43, #66 | 11-10, 12-01 |
| #23 | README·성능 정리·회고 (**열림**, 7항 참고) | #44 | 11-11 |

기타: #45 (gradle 캐시·빌드 산출물 추적 해제), #46 (설정 정리와 이슈 템플릿 교체 포함).

### M5 AI 보조 기능

판정에는 쓰지 않는다(ADR-009). 기본 꺼짐.

| 이슈 | 내용 | PR | 병합일 |
|---|---|---|---|
| #67 | 불일치 원인 분석과 처리 제안 | #73 | 12-06 |
| #68 | Job 결과 요약 | #74 | 12-06 |
| #69 | 자연어 검색 (필터 값 변환만) | #88 | 12-07 |
| #70 | 원인 패턴 묶기 (`/jobs/{id}/groups`) | #89 | 12-07 |
| #71 | CSV 컬럼 매핑 제안 | #90 | 12-08 |
| #72 | 로컬 Ollama 기본, Claude 선택 | #91 | 12-09 |

### M6 실무 적용

| 이슈 | 내용 | PR | 병합일 | 상태 |
|---|---|---|---|---|
| #75 | 로드맵 설계, ADR-011~014 | #92 | 12-09 | 완료 |
| #76 (P0) | Flyway 도입, `ddl-auto: validate` | #93 | 12-09 | 완료 |
| #77 (P1) | 대조 기간 `periodFrom/periodTo`, `outOfPeriodA/B` | #94 | 12-10 | 완료 |
| #78 (P3) | 취소·부분취소 순액 대조 `NET` | #95 | 12-10 | 완료 |
| #79 (P5) | 파일 SHA-256 중복 업로드 방지, `force=true` | #96 | 12-10 | 완료 |
| #80 (P9) | 재실행 시 `SUPERSEDED` 보존·이어받기, Job 삭제 API | #97 | 12-11 | 완료 |
| #81 (P10) | 처리 사유 코드, 결과·이력 CSV 내보내기 | #99 | 12-11 | 완료 |
| #82 (P8) | 알림 3규칙, 운영 지표 | #100 | 12-12 | 완료 (후속 규칙 3개 남음) |
| #83 (P2) | 날짜 경계 유예, 보류(tentative) | #101 | 12-12 | 완료 |
| #84 (P4) | 연속 추적, 자동 해소 | #102 | 12-12 | 완료 |
| #85 (P6) | 원천 수집 어댑터, 수집 완전성 검증 | #104 | 12-13 | 완료 |
| #86 (P7) | 기간 기반 정기 대조 | #105 | 12-13 | 완료 |
| #87 (P11) | 원천 데이터 보존 기간과 정리 | #106 | 12-13 | 완료 |

### 마일스톤 밖

| 이슈 | 내용 | 상태 |
|---|---|---|
| #98 | 웹 화면 실무화 (업로드·실행, Job 이력, 처리 화면) | 완료 (#107) |
| #108 | 긴 값이 있는 행이 업로드 전체를 실패시키는 문제 | 완료 (#109) |
| #111 | AI 가 `IGNORED` 를 권장하는 문제 (`KEEP_OPEN` 으로 제한) | 수정 커밋, PR 병합 전 |

## 3. 현재 동작 규칙

### 대조
- 대상: 결제 `paid`, `cancelled`, `partial_cancelled` / 주문 `PAID`, `CANCELED`. 그 밖의 상태는 제외 건수로만 센다.
- 전략: `EXACT`(금액+상태, 기본), `AMOUNT_ONLY`(금액), `NET`(금액 - 취소·환불 금액, `partial_cancelled` 는 `PAID`).
- 실행 모드: `IN_MEMORY`(기본), `CHUNKED`(`MOD(CRC32(key), 16)`, MySQL 전용. H2 에서는 400).
- 기간: `[periodFrom, periodTo+1일)`. 둘 다 지정해야 한다.
- 유예: `graceMinutes` 0~1440. 넓게 읽고, 키의 가장 이른 시각이 기간 안인 키만 보고한다. 기간 끝에서 유예 안쪽의 짝 없는 건은 `tentative=true`(`CUTOFF`).

### Job
- 동일 Job = 결제 배치 + 주문 배치 + 전략 (+ 기간) (+ 유예). 성공했으면 재사용(200), 새 실행은 201, 실행 중이면 409.
- `force=true`: 기존 Job 을 `SUPERSEDED` 로 남기고 새로 실행한다. 새 실행이 실패하면 기존 Job 을 `SUCCESS` 로 되돌린다.
- 서버 재시작으로 남은 `PENDING/RUNNING` 은 `FAILED` 로 정리한다 (서버 한 대 전제).

### 불일치 처리
- `OPEN → RESOLVED / IGNORED`, 되돌리기는 `OPEN` 으로만.
- `IGNORED` 는 사유 필수(`TIMING`, `TEST_ORDER`, `MANUAL_ADJUSTED`, `KNOWN_ISSUE`, `DUPLICATE_SOURCE`, `OTHER`), `OTHER` 는 메모 필수.
- 이력에는 처리 주체(`USER` / `SYSTEM`)가 남는다. 대체된 Job 의 불일치는 바꿀 수 없다(409).

### 자동 해소와 이어받기 (기간이 있는 Job 만)
- 비교 범위 scope = 전략 + 기간. **유예는 scope 에 넣지 않는다.**
- 직전 성공 Job(대체 제외)의 `OPEN` 인데 이번에 없는 키 → `RESOLVED` (`system:auto`).
- 직전 `IGNORED/RESOLVED` + 같은 키·같은 유형 → 상태와 사유를 이어받는다.
- 자동 해소한 것을 사람이 다시 열면 다시 닫지 않는다.
- `firstSeenJobId` 는 대체된 Job 까지 보고 이어 적는다.
- 실패해도 Job 은 성공이며 `POST /api/jobs/{id}/carry-over` 로 다시 돌린다.

### 보류 건의 취급
목록·대시보드·CSV 내보내기·패턴 묶기·알림 OPEN 건수·`recon.mismatch.open` 지표의 기본값은 **확정 건만**이다. 조회와 내보내기는 `tentative=true|all` 로 바꾼다.

### 원천 수집
- `POST /api/ingest`(ADMIN, 31일 이내). 결제는 PortOne V2(생성 시각 기준, 재시도 3회), 주문은 폴더의 `orders_yyyyMMdd.csv`.
- 건수·합계 불일치, 중간 페이지 실패, 받는 중 건수 변동(2회 재시도 후)은 배치를 만들지 않는다.

### 정기 대조
- `recon.schedule.mode=DAILY_PERIOD`: 매일 03:00 에 어제를 수집·대조, 시작할 때 최근 7일 따라잡기, 보류가 있던 날짜는 다음 날 한 번 재대조(이전 Job 은 `SUPERSEDED`).
- `scheduled_run.run_date UNIQUE` 로 날짜당 한 곳만 실행한다.

### 원천 데이터 보존
- `recon.retention.source-days`(기본 0 = 끔). 기간이 지난 배치의 원천 행만 지우고 배치 정보·Job·불일치·이력은 남긴다.
- `OPEN` 불일치나 실행 중 Job 이 있는 배치는 건너뛴다. 정리된 배치로 Job 을 요청하면 409.
- 정리할 때 `content_hash` 를 비운다. 남기면 같은 파일을 다시 올릴 때 원천 행이 없는 배치를 재사용하게 된다.

### 웹 화면
- `/upload`(ADMIN), `/jobs`, `/mismatches`, `/jobs/{id}/groups`, `/dashboard`. 변경 버튼은 ADMIN 에게만 보이고 권한 검사는 서버가 한다.
- 2026-12-13 에 메모리 DB(H2)로 띄워 업로드 → 대조 → 무시(사유) → 일괄 해결, 일반 사용자의 숨김·403 을 브라우저에서 확인했다. MySQL 로는 확인하지 않았다.

### 알림과 지표
- 규칙: `JOB_FAILED`, `MISMATCH_SPIKE`(OPEN 100건 이상, 또는 직전 성공 대비 50% 이상 증가이며 10건 이상), `AMOUNT_GAP`(금액 차이 합계 100,000 이상).
- 채널: `log`(기본), `slack`, `mail`. `notification_log UNIQUE(rule, job_id)`. 실패한 알림은 다시 보내지 않는다.
- 지표: `recon.job.duration`, `recon.job.mismatches`, `recon.mismatch.open`, `recon.ingest.rows`. `/actuator/prometheus` 는 `PROMETHEUS_ENABLED=true` 일 때만, ADMIN 만.

## 4. 스키마 버전

| 버전 | 이슈 | 변경 |
|---|---|---|
| V1 | #76 | 기존 스키마 baseline (수정 금지) |
| V2 | #77 | `reconciliation_job.period_from/period_to` 등 대조 기간 |
| V3 | #78 | `source_payment.cancel_amount`, `source_order.refund_amount` |
| V4 | #79 | `upload_batch.content_hash`, `UNIQUE(type, content_hash)` |
| V5 | #80 | Job 상태 `SUPERSEDED`, `superseded_by_job_id` |
| V6 | #81 | `mismatch.reason`, 이력의 `reason` (기존 `IGNORED` 는 `OTHER`) |
| V7 | #82 | `notification_log` |
| V8 | #83 | `grace_minutes`, `mismatch.tentative/tentative_reason` |
| V9 | #84 | `scope_key`, `mismatch.first_seen_job_id` |
| V10 | #85 | `upload_batch.origin`, `period_from/to`, `expected_rows`, `expected_amount_sum`, `verified` |
| V11 | #86 | `scheduled_run` |
| V12 | #87 | `upload_batch.purged_at`, `retention_run` |

다음 마이그레이션은 V13 이다. 적용된 파일은 고치지 않는다.

현재 테이블 13개: `app_user`, `upload_batch`, `source_payment`, `source_order`, `reconciliation_job`, `mismatch`, `mismatch_status_history`, `mismatch_ai_analysis`, `mismatch_group_label`, `job_ai_summary`, `notification_log`, `scheduled_run`, `retention_run`. [wiki-5 ERD](wiki-pages/wiki-5-erd.md) 첫 부분에 현재 ERD 가 있다. 전체 컬럼은 마이그레이션 파일이 원본이다.

## 5. 설정 키

비밀값은 `.env` 에만 둔다. 예시는 [`.env.example`](../.env.example), 기본값은 `src/main/resources/application.yml`.

| 영역 | 키 |
|---|---|
| 원천 수집 | `PORTONE_API_SECRET`, `INGEST_DROP_FOLDER`, `recon.ingest.require-control-file`(false) |
| DB | `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD` |
| 계정·포트 | `ADMIN_USERNAME`, `ADMIN_PASSWORD`, `server.port` |
| 적재·청크 | `recon.jdbc.batch-size`(1000), `recon.chunk.partitions`(16), `recon.engine.default-mode` |
| 주기 대조 | `recon.schedule.enabled`(false), `cron`, `strategy` |
| AI | `AI_ENABLED`(false), `AI_PROVIDER`(ollama), `OLLAMA_BASE_URL`, `OLLAMA_MODEL`, `ANTHROPIC_API_KEY` |
| 알림 | `NOTIFY_CHANNEL`, `NOTIFY_BASE_URL`, `SLACK_WEBHOOK_URL`, `NOTIFY_MAIL_FROM`, `NOTIFY_MAIL_TO`, `spring.mail.*`, `recon.notify.*` |
| 지표 | `PROMETHEUS_ENABLED`(false) |

## 6. 확인하지 못한 것

2026-12-14 에 [수동 테스트](manual-test/README.md) 00~07장을 실행했다. Flyway 마이그레이션 12개의 MySQL 적용, 보존 정리의 MySQL 실행, 로컬 Ollama 호출, 내보낸 CSV 의 Excel 확인은 그때 확인해 아래에서 뺐다.

| 항목 | 출처 |
|---|---|
| 실제 PortOne API 호출 (요청 형식, `page.totalCount` 의 의미, 상태값) | #85 |
| 서버 두 대를 실제로 띄운 정기 대조 (스레드 동시 실행 테스트로만 확인) | #86 |
| 보존 정리의 대량 삭제 소요 시간 (MySQL 실행 자체는 2026-12-14 확인) | #87 |
| 실제 Slack·메일 서버로 알림 전송 | PR #100 |
| 실제 Claude API 호출 | PR #73, #74, #88~#91 |
| AI 컬럼 매핑 제안 화면(AI-03) | 수동 테스트 05장 |
| `NET`(#78), 재실행(#80) 화면을 브라우저로 확인 | PR #95, #97 |
| 로컬 100만 건 `expected.properties` 회귀 (1만·10만은 2026-12-14 확인) | PR #94 |
| #82~#84 병합 후 100만 건 성능 재측정 | 측정하지 않음 |
| H2 로는 검증되지 않는 `CHUNKED` 경로의 자동 테스트 (Testcontainers 없음) | README 9항 |

## 7. 남은 작업

### 열린 이슈
- **#112**: 수동 테스트 실행 결과 기록과 가이드 보정.
- **#111**: AI 권장값 제한. 수정 커밋 후 PR 병합 전.
- **#23**: README 새 환경 실행 확인, 성능 요약, 아키텍처·ERD 최종본, 회고, 다음 단계 정리. 회고(README 11항, `wiki-10`)는 아직 비어 있다.

### #82 의 후속 알림 규칙 (이슈는 닫혔지만 체크하지 않은 항목)
- `RUN_MISSED` (지금 가능), `INGEST_FAILED` (지금 가능), `CARRY_OVER_FAILED` (지금 가능). Job 이 없는 알림은 `UNIQUE(rule, target_key)`.

### 알려진 한계
- 퍼지 매칭, Excel 입력, 분할 결제 미지원. 업로드(CSV 파싱)는 청크 대상이 아니다.
- Job 은 동기 실행이다.
- 유예보다 시각 차이가 큰 짝은 두 날짜에 각각 누락으로 보고될 수 있다.
- 보류 여부는 시각 위치로만 정해진다. 다음 날 데이터를 받은 뒤에도 짝이 없는 경계 건은 `tentative=true` 로 남아 기본 목록·알림에서 빠진다 (`tentative=true` 로 조회).
- 같은 기간을 새 파일로 손수 다시 대조하면, 남아 있는 불일치가 이전 Job 과 새 Job 에 겹쳐 보인다 (정기 재대조는 이전 Job 을 대체 처리한다).
- `/api/**` 는 CSRF 검사를 하지 않는다. 화면이 세션 로그인으로 이 API 를 부르므로, 운영 전에 쿠키 `SameSite` 설정이나 CSRF 적용을 검토해야 한다.
- 서버 종료로 `FAILED` 정리된 Job 은 알리지 않는다. 재시작 복구는 서버 한 대 전제다.
- GitHub 위키는 2026-12-01 이후 갱신되지 않았다. 최신 원고는 저장소의 `docs/wiki-pages/` 다.

## 8. 작업 방식

- Issue 를 먼저 만들고 번호를 브랜치·커밋에 붙인다. 브랜치 `feature|fix|perf|test|docs|chore/<issue>-<summary>`.
- 커밋: Conventional Commits, 한국어, 끝에 `(#이슈번호)`.
- 코드 변경 후 `./gradlew test` 통과. 성능 수치가 바뀌면 README 성능 표와 `wiki-7` 을 함께 고친다.
- #85 부터는 한 이슈를 **깃 풀 → 코드·문서 수정 → 커밋 → push → PR → 머지 → 이슈 체크리스트** 한 세트로 진행한다.

### 옛 워크트리 폴더 (작업 PC 한정)
`.claude/worktrees/` 의 옛 `issue-*` 폴더는 `.git` 이 없어진 경로를 가리켜 git 이 인식하지 못한다. 그 안의 구현은 #83~#87, #98 에서 모두 옮겨 머지했다. 지우기 전에 작업 PC 에서 한 번 확인한다 (방법은 [wiki-9 TS-002](wiki-pages/wiki-9-troubleshooting.md), 기준 커밋 `70cfa29`).
