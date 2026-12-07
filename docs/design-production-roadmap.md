# 실무 적용 로드맵 (M6) — 설계

> 상태: **설계(제안)**. 아직 구현하지 않았다.
> 이슈 번호는 등록할 때 정해지므로 이 문서에서는 `P1` ~ `P8` 로 부른다. 등록한 뒤 실제 번호로 바꾼다.
> 이슈 본문(복붙용)은 [issues.md 의 M6](issues.md#m6-실무-적용-설계) 에 있다.

## 0. 왜 필요한가

지금 Recon 은 "CSV 두 개를 올리면 정확히 대조한다" 까지 완성되어 있다. 실무에서 매일 운영하려면 세 가지가 부족하다.

| 부족한 점 | 실무에서 생기는 일 |
|---|---|
| 결제 도메인 예외(날짜 경계, 취소·부분취소) | 정상 거래가 매일 `MISSING`, `VALUE_DIFF` 로 잡혀 노이즈가 된다. 운영자가 결과를 믿지 않게 된다 |
| 사람이 CSV 를 받아 올려야 함 | 매일 반복하기 어렵고, 같은 파일을 두 번 올리는 실수가 생긴다 |
| 결과를 아무도 보지 않으면 끝 | Job 실패, 불일치 급증을 늦게 안다 |

그래서 순서는 **도메인 예외 → 자동화 → 알림** 이다. 예외 처리 없이 자동화하면 거짓 불일치만 자동으로 쌓인다.

## 1. 지켜야 할 불변식 (모든 이슈 공통)

| 불변식 | 이 로드맵에서 지키는 방법 |
|---|---|
| 대조 결과는 결정적, `expected.properties` 와 100% 일치 | 새 규칙은 모두 **입력값(행 데이터·요청 파라미터)만으로** 판정한다. 현재 시각(`now()`)을 판정에 쓰지 않는다. 생성기에 새 시나리오와 정답을 함께 추가한다 |
| 기존 정답과의 호환 | 새 동작은 **옵트인**. 기간·유예·NET 전략을 지정하지 않은 요청은 지금과 똑같이 동작하고, 기존 `data/*/expected.properties` 가 그대로 통과해야 한다 |
| 키 하나당 불일치 1건 | 유형 우선순위(ADR-003)는 그대로. 새 정보(보류 사유, 순액)는 **유형이 아니라 속성**으로 붙인다 |
| IN_MEMORY = CHUNKED | 새 규칙은 키 단위로만 판단한다. 키를 넘나드는 판단이 없으므로 해시 파티션(ADR-004)과 충돌하지 않는다. `ChunkEquivalenceTest` 에 새 시나리오 추가 |
| 멱등성·동시 실행 방지 | Job 키에 기간·옵션을 포함한다. 수집·정기 실행도 DB UNIQUE 로 최종 방어(ADR-005 와 같은 방식) |
| 상태 변경은 전이 규칙 + 이력, 일괄은 전부 또는 전무 | 자동 해소도 `MismatchStatusService` 를 거쳐 이력을 남기고, 한 Job 분량을 한 트랜잭션으로 처리한다 |
| 판정에 AI 를 넣지 않는다 | 이 로드맵의 판정 로직은 모두 규칙이다. AI 는 쓰지 않는다 |

## 2. 이슈 구성과 의존 관계

| ID | 단계 | 제목 | 크기 | 선행 |
|---|---|---|---|---|
| P1 | 도메인 예외 | 대조 기간(window) 과 거래 시각 도입 | M | - |
| P2 | 도메인 예외 | 날짜 경계 유예와 보류(tentative) 표시 | M | P1 |
| P3 | 도메인 예외 | 취소·부분취소 순액 대조 (`NET` 전략) | M | - |
| P4 | 도메인 예외 | 불일치 연속 추적과 자동 해소 | L | P1 |
| P5 | 자동화 | 업로드 중복 방지 (파일 해시) | S | - |
| P6 | 자동화 | 원천 수집 어댑터 (PortOne API, 내부 주문) | L | P1, P5 |
| P7 | 자동화 | 기간 기반 정기 대조 (자동 수집 → 대조 → 자동 해소) | M | P4, P6 |
| P8 | 알림 | 알림 채널과 규칙 (Slack, 메일) | M | - (P4 이후 규칙 추가) |

```
P1 ──▶ P2
 │
 ├───▶ P4 ──────────┐
 │                  ▼
 └───▶ P6 ───────▶ P7
P5 ────▶ P6
P3 (독립)          P8 (독립, P7 이후 "정기 실행 누락" 규칙 추가)
```

동시에 진행할 수 있는 묶음: `P1`·`P3`·`P5`·`P8` 은 서로 파일이 거의 겹치지 않는다.

---

## 3. 이슈별 설계

### P1. 대조 기간(window) 과 거래 시각 도입

**문제**: 지금 Job 은 "배치 두 개" 를 통째로 비교한다. 배치에 며칠치가 섞여 있거나, 하루치를 잘라 대조하는 개념이 없다. 대조 엔진이 쓰는 `Row(key, amount, status)` 에는 시각이 없다.

**설계**
- `Row` 에 거래 시각을 더한다: `Row(key, amount, status, occurredAt)`
  - A(결제): `paid_at`, B(주문): `ordered_at`. 둘 다 이미 원천 테이블에 있다 → 스키마 변경 없음
  - `RowLoader` 의 조회 컬럼 3개 → 4개. CHUNKED 쿼리도 같이 수정
- `JobRequest` 에 선택 파라미터 `periodFrom`, `periodTo` (`yyyy-MM-dd`, 반열린 구간 `[from, to+1일)`, Asia/Seoul)
  - 지정하지 않으면 **지금과 똑같이** 배치 전체를 대조한다
  - 지정하면 `occurredAt` 이 구간 안인 행만 대조 범위에 넣는다. 구간 밖 행은 `excludedA/B` 와 따로 `outOfPeriodA/B` 로 센다
- Job 키(`jobKey`) = `결제배치:주문배치:전략:기간` (기간 없으면 지금 형식 그대로 → 기존 Job 재사용 유지)
- `reconciliation_job` 에 `period_from`, `period_to` 컬럼 추가 (nullable)

**왜 "배치 + 기간" 둘 다인가**: P6 에서 API 로 수집하면 배치 하나가 정확히 하루치가 되지만, CSV 업로드는 여러 날이 섞여 올 수 있다. 기간 필터를 대조 쪽에 두면 두 경우를 같은 코드로 처리한다.

**테스트**: 기간 없는 요청이 기존 `expected` 와 일치(회귀), 기간 경계(00:00:00 포함, 다음날 00:00:00 제외), IN_MEMORY = CHUNKED.

---

### P2. 날짜 경계 유예와 보류(tentative) 표시

**문제**: 23:59 주문, 00:01 결제는 정상 거래다. 그런데 하루 단위로 자르면 주문 쪽 Job 에서는 `MISSING_IN_A`, 다음날 Job 에서는 `MISSING_IN_B` 로 **두 번** 잡힌다.

**설계** (P1 의 기간을 전제로 한다)
- 요청 파라미터 `graceMinutes` (기본 0 = 지금 동작). 운영 기본값 제안: 30분
- **읽는 범위를 넓히고, 보고하는 범위는 그대로** 둔다
  - 읽기: 양쪽 모두 `[from - grace, to + grace)`
  - 매칭: 넓힌 범위 전체로 키를 맞춘다 → 00:01 결제가 23:59 주문과 짝이 된다
  - 보고: 짝이 된 쌍 또는 단독 행 가운데 **"대표 시각" 이 `[from, to)` 안인 키만** 불일치로 기록한다. 대표 시각 = 그 키의 가장 이른 `occurredAt`
  - 이렇게 하면 경계를 넘는 키는 **딱 한 날짜의 Job 에만** 속한다 (이중 보고 없음)
- 그래도 짝이 없는 `MISSING_*` 가운데, 시각이 `to - grace` 이후인 건은 상대편 데이터가 아직 안 들어왔을 수 있다 → `tentative = true`, `tentative_reason = 'CUTOFF'`
  - 유형은 그대로 `MISSING_*` (불일치 1건 규칙 유지). 상태도 `OPEN`
  - 목록·대시보드·알림 기본값에서 보류 건을 구분해 보여 준다 (필터 `tentative=false` 기본)
  - 다음 날짜 Job 에서 짝이 맞으면 P4 의 자동 해소로 닫힌다
- `mismatch` 에 `tentative`(boolean, 기본 false), `tentative_reason`(varchar 20, nullable) 추가

**결정성**: 판정에 쓰는 것은 행의 `occurredAt` 과 요청의 `from/to/grace` 뿐이다. 실행 시각과 무관하므로 같은 요청은 항상 같은 결과.

**생성기**: `--cutoff-rate` 옵션으로 경계를 넘는 정상 거래와 진짜 누락을 섞어 만들고, `expected.properties` 에 `tentative=` 건수를 추가한다.

---

### P3. 취소·부분취소 순액 대조 (`NET` 전략)

**문제**: PortOne 결제는 부분취소가 되면 `amount`(원 결제액)와 `cancel_amount`(누적 취소액)가 따로 있다. 주문 쪽은 환불 후 금액이 남는다. 지금 `EXACT` 는 원 결제액과 주문 금액을 비교하므로 부분취소 건이 모두 `VALUE_DIFF` 가 된다.

**설계**
- 결제 CSV 에 선택 컬럼 `cancel_amount` (없으면 0), 주문 CSV 에 선택 컬럼 `refund_amount` (없으면 0)
  - `source_payment.cancel_amount`, `source_order.refund_amount` 컬럼 추가 (기본 0)
  - 기존 CSV 는 그대로 올라간다. #71 매핑 제안의 표준 컬럼 목록에도 추가
- 상태 정규화(ADR-007, `ScopeRules`) 확장: A `partial_cancelled` → `PAID`(부분취소도 결제 유지), 범위 안에 포함
- 새 전략 `NET` (`MatchingStrategy` 구현 하나 추가, ADR-001)
  - A 순액 = `amount - cancel_amount`, B 순액 = `total_amount - refund_amount`
  - 순액이 다르면 `VALUE_DIFF`. 상태 비교는 `EXACT` 와 같음
  - `diff_detail` 에 원액·취소액·순액을 모두 남긴다: `{"netAmount":{"a":30000,"b":25000},"gross":{"a":50000,"b":50000},"cancel":{"a":20000,"b":25000}}`
- `Row` 에 순액을 계산해 넣을지, 원액·취소액을 둘 다 넣을지 → **둘 다 넣는다** (`EXACT` 는 원액, `NET` 은 순액을 쓰도록 전략이 고른다)
- `EXACT` 의 동작은 바꾸지 않는다 → 기존 정답 유지

**생성기**: `--partial-cancel-rate` 옵션. `NET` 기준 정답을 `expected-net.properties` 로 따로 만든다.

---

### P4. 불일치 연속 추적과 자동 해소

**문제**: 불일치는 Job 마다 새로 만들어진다(`UNIQUE(job_id, match_key)`). 그래서
- 어제 `IGNORED` 로 처리한 건이 오늘 Job 에서 다시 `OPEN` 으로 나온다
- 어제의 `OPEN` 이 오늘 해결됐는지 사람이 직접 비교해야 한다

**설계**
- **대조 범위 키(scope)** 를 정의한다: `scope_key = 전략 + 기간`. 같은 scope 의 Job 끼리만 이어 본다
  - 기간 없는 Job(배치 전체 대조)은 이어 보지 않는다 → 기존 동작 그대로
  - P7 의 재수집(같은 날짜를 다시 대조)이 이 경우다
- `reconciliation_job.scope_key` 컬럼 추가 (nullable, 인덱스)
- Job 성공 후(`JobSucceededEvent`, 커밋 이후) 같은 scope 의 **직전 성공 Job** 과 비교한다
  1. **해소**: 직전 Job 의 `OPEN` 불일치 중 이번 Job 에 같은 키가 없으면 → `RESOLVED`, 처리자 `system:auto`, 메모 `Job #N 에서 해소`
  2. **이어받기**: 직전 Job 에서 `IGNORED`/`RESOLVED` 였고 이번에도 같은 키·같은 유형이면 → 이번 불일치도 같은 상태로 만든다. 메모 `Job #M 의 처리 이어받음`. (유형이 바뀌었으면 이어받지 않고 `OPEN` → 사람이 다시 본다)
  3. **연속 표시**: `mismatch.first_seen_job_id` 를 기록해 "며칠째 남아 있는지" 를 보여 준다
- 모든 변경은 `MismatchStatusService` 의 일괄 변경 경로로 → 전이 규칙 검증 + 이력 기록 + **한 트랜잭션(전부 또는 전무)**
- 자동 처리를 사람 처리와 구분하기 위해 이력에 `actor_type`(USER / SYSTEM) 추가
- 실패해도 Job 결과는 그대로다(이벤트 리스너 실패가 Job 을 실패시키지 않는다). 대신 다시 돌릴 수 있도록 API `POST /api/jobs/{id}/carry-over` 를 둔다 (멱등: 이미 처리된 건은 건너뜀)

**왜 "직전 성공 Job" 하나만 보나**: 여러 Job 을 거슬러 올라가면 순서·경쟁 조건이 복잡해진다. 직전 하나와만 비교해도 매일 실행이면 연쇄로 이어진다.

**결정성**: 대조 판정 자체는 바뀌지 않는다. 자동 해소는 판정 이후의 **상태 관리** 이고, 입력(두 Job 의 결과)만으로 정해진다.

---

### P5. 업로드 중복 방지 (파일 해시)

**문제**: 같은 파일을 두 번 올리면 배치가 두 개 생기고, Job 도 다른 키로 두 번 돈다.

**설계**
- 업로드 시 파일 바이트의 SHA-256 을 계산해 `upload_batch.content_hash` 에 저장
- `UNIQUE(type, content_hash)` 로 최종 방어 (ADR-005 와 같은 방식)
- 같은 해시가 있으면 새로 적재하지 않고 **기존 배치를 돌려준다** (HTTP 200, `reused: true`). 새로 적재하면 201
- `force=true` 면 그래도 적재하고, 그 배치의 `content_hash` 는 NULL 로 둔다 (MySQL UNIQUE 는 NULL 을 여러 개 허용 → 의도한 중복만 통과)
- 매핑(`mapping`)이 다르면 같은 파일이라도 결과가 다르다 → 해시 입력 = 파일 바이트 + 정규화한 매핑 JSON

---

### P6. 원천 수집 어댑터 (PortOne API, 내부 주문)

**문제**: CSV 를 사람이 내려받아 올리는 방식은 매일 운영이 어렵다.

**설계**
- 인터페이스 `SourceFetcher` (패키지 `ingest`)
  ```java
  interface SourceFetcher {
      UploadType type();                       // PAYMENT | ORDER
      Stream<RawRecord> fetch(LocalDate from, LocalDate to);   // 기간의 원천 행
  }
  ```
  - 가져온 행은 **CSV 업로드와 같은 검증·적재 경로**(`*CsvMapper` 의 검증 규칙, `SourceRowWriter` JDBC batch)를 탄다 → 대조 쪽은 출처를 모른다
  - `upload_batch` 에 `origin`(CSV / API), `period_from`, `period_to` 추가
- 구현체
  - `PortOnePaymentFetcher`: PortOne 결제 목록 API, 기간 필터 + 페이지 반복. 키는 `.env` 의 `PORTONE_API_SECRET`. 요청 실패는 지수 백오프 3회 재시도, 그래도 실패하면 배치를 만들지 않는다(부분 적재 없음)
  - `OrderDbFetcher` 또는 `OrderApiFetcher`: 내부 주문은 회사마다 다르므로 인터페이스만 정하고, 기본 구현은 **지정 폴더의 CSV 를 읽는 `DropFolderFetcher`** 로 둔다 (실무에서 가장 흔한 연동 방식)
- 수집 결과의 멱등성: P5 의 해시를 그대로 쓴다. 같은 기간을 다시 가져와 내용이 같으면 기존 배치 재사용, 달라졌으면 새 배치(재수집)
- API `POST /api/ingest` (`type`, `from`, `to`) — ADMIN. 수동 재수집용
- 테스트: 외부 API 는 `MockRestServiceServer` 로 대체 (네트워크 없이 `./gradlew test` 통과)

**보안**: API 키는 `.env` 에만. 로그에 요청 헤더·키를 남기지 않는다. 받은 개인정보(구매자 이름·연락처)는 대조에 필요 없으므로 **적재하지 않는다**.

---

### P7. 기간 기반 정기 대조

**문제**: 지금 `ReconciliationScheduler` 는 "가장 최근 배치 두 개" 를 짝지어 대조한다. 어느 날짜를 대조했는지 알 수 없고, 하루를 건너뛰어도 모른다.

**설계**
- 새 테이블 `scheduled_run(run_date UNIQUE, status, job_id, attempts, last_error, updated_at)`
- 매일 정해진 시각(기본 03:00)에 **대상 날짜 = 어제** (Asia/Seoul, `Clock` 주입으로 테스트 가능)
  1. `scheduled_run` 에 그 날짜 행을 만든다 (UNIQUE → 서버 여러 대여도 한 대만 진행)
  2. P6 로 결제·주문 수집 → 배치 2개
  3. 기간 = 그 날짜, `graceMinutes` 는 설정값으로 Job 실행 (P1, P2)
  4. 성공하면 P4 의 이어받기·자동 해소가 이벤트로 이어진다
  5. 결과를 `scheduled_run` 에 기록
- **빠진 날짜 따라잡기**: 시작할 때 최근 N일(기본 7) 중 `SUCCESS` 가 아닌 날짜를 순서대로 다시 돈다
- **보류 재확인**: 어제 Job 의 `tentative` 건이 있으면, 오늘 데이터가 들어온 뒤 어제 날짜를 한 번 더 대조한다 (같은 scope 의 새 Job → P4 가 해소 처리)
- 기존 `recon.schedule.*`(최근 배치 방식)는 `recon.schedule.mode=LATEST_BATCH | DAILY_PERIOD` 로 남겨 하위 호환
- 상태 확인 API `GET /api/scheduled-runs?from&to`

---

### P8. 알림 채널과 규칙

**설계**
- 인터페이스 `Notifier { void send(Notification n); }` — 구현: `SlackWebhookNotifier`, `EmailNotifier`(spring-mail), `LogNotifier`(기본, 설정 없을 때)
  - Webhook URL, SMTP 계정은 `.env`
- 규칙 (설정으로 켜고 끈다, 판정은 서버가 계산한 숫자로만)
  | 규칙 | 조건 |
  |---|---|
  | `JOB_FAILED` | Job 실패 (새 이벤트 `JobFailedEvent`) |
  | `MISMATCH_SPIKE` | 보류 제외 신규 `OPEN` 건수 ≥ 임계치, 또는 직전 같은 scope Job 대비 증가율 ≥ 임계치 |
  | `AMOUNT_GAP` | `VALUE_DIFF` 금액 차이 합계 ≥ 임계치 |
  | `RUN_MISSED` | P7 이후. 정기 실행이 정해진 시각 + 1시간까지 `SUCCESS` 가 아님 |
- 이벤트는 `@TransactionalEventListener(AFTER_COMMIT)` + 비동기. 알림 실패가 Job 에 영향을 주지 않는다
- 중복 방지: `notification_log UNIQUE(rule, job_id)` → 같은 Job 에 같은 알림은 한 번만
- 메시지에는 건수·금액·Job 링크만 넣는다. 매칭 키나 개인정보는 넣지 않는다

---

## 4. 스키마 변경 요약

| 테이블 | 추가 컬럼 | 이슈 |
|---|---|---|
| `reconciliation_job` | `period_from`, `period_to`, `grace_minutes`, `scope_key`, `out_of_period_a/b`, `tentative_count` | P1, P2, P4 |
| `mismatch` | `tentative`, `tentative_reason`, `first_seen_job_id` | P2, P4 |
| `mismatch_status_history` | `actor_type` | P4 |
| `source_payment` / `source_order` | `cancel_amount` / `refund_amount` (기본 0) | P3 |
| `upload_batch` | `content_hash`, `origin`, `period_from`, `period_to` | P5, P6 |
| 새 테이블 | `scheduled_run`, `notification_log` | P7, P8 |

지금은 `ddl-auto: update` 라 컬럼 추가는 자동으로 된다. 다만 운영 적용 전에는 마이그레이션 도구(Flyway) 도입이 필요하다 → P1 착수 전에 별도 이슈로 검토 권장.

## 5. 관련 ADR (제안)

- [ADR-011](wiki-pages/wiki-8-adr.md#adr-011-날짜-경계는-넓게-읽고-대표-시각으로-한-날짜에만-보고한다): 날짜 경계는 넓게 읽고 대표 시각으로 한 날짜에만 보고한다
- [ADR-012](wiki-pages/wiki-8-adr.md#adr-012-불일치는-job-단위로-두고-같은-scope-의-직전-job-과-이어-본다): 불일치는 Job 단위로 두고 같은 scope 의 직전 Job 과 이어 본다
- [ADR-013](wiki-pages/wiki-8-adr.md#adr-013-외부-수집은-csv-업로드와-같은-적재-경로를-쓴다): 외부 수집은 CSV 업로드와 같은 적재 경로를 쓴다

## 6. 이번 범위에서 하지 않는 것

- 정산 대사(주문 ↔ 결제 ↔ PG 정산·입금 3-way), 여러 PG 동시 지원
- 담당자 지정·코멘트·SLA 같은 처리 흐름, 엑셀 내보내기
- 조회 전용·회계 역할 추가, 개인정보 마스킹 정책
- 웹 화면에서의 업로드·Job 실행

이것들은 M6 이 끝난 뒤 다음 단계로 다시 정리한다.
