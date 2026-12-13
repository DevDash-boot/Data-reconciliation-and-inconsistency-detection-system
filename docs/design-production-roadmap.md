# 실무 적용 로드맵 (M6) — 설계

> 상태: **`P0` ~ `P11` 구현 완료** (#76 ~ #87). 이 문서는 설계 근거로 남긴다. 현재 동작은 [프로젝트 전체 기록](PROJECT-RECORD.md) 3절을 본다.
> 이 문서에서는 `P0` ~ `P11` 로 부른다. GitHub 이슈 번호는 2절 표의 "이슈" 열을 본다 (마일스톤 `M6 실무 적용`, #76 ~ #87).
> `P0`, `P9` ~ `P11` 과 P6·P8 의 일부 항목은 1차 설계(P1~P8)를 실무 기준으로 다시 검토하며 보완했다 (2.1 절).
> 이슈 본문(복붙용)은 [issues.md 의 M6](issues.md#m6-실무-적용-설계) 에 있다.

## 0. 왜 필요한가

지금 Recon 은 "CSV 두 개를 올리면 정확히 대조한다" 까지 완성되어 있다. 실무에서 매일 운영하려면 네 가지가 부족하다.

| 부족한 점 | 실무에서 생기는 일 |
|---|---|
| 결제 도메인 예외(날짜 경계, 취소·부분취소) | 정상 거래가 매일 `MISSING`, `VALUE_DIFF` 로 잡혀 노이즈가 된다. 운영자가 결과를 믿지 않게 된다 |
| 사람이 CSV 를 받아 올려야 함 | 매일 반복하기 어렵고, 같은 파일을 두 번 올리는 실수가 생긴다 |
| 결과를 아무도 보지 않으면 끝 | Job 실패, 불일치 급증을 늦게 안다 |
| 운영 안전장치(스키마 이력, 재실행 시 이력 보존, 감사 근거, 데이터 보존) | 운영 DB 변경을 되돌릴 수 없고, 재실행 한 번에 처리 이력이 사라지고, 감사에서 "왜 무시했는가" 를 소명하지 못한다 |

그래서 순서는 **기반(P0) → 도메인 예외 → 자동화 → 알림** 이고, 운영 안전(P9~P11)은 해당 기능 직전에 끼워 넣는다. 예외 처리 없이 자동화하면 거짓 불일치만 자동으로 쌓이고, 이력 보존 없이 자동 해소를 넣으면 재실행 한 번에 연쇄가 끊긴다.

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

| ID | 이슈 | 단계 | 제목 | 크기 | 선행 |
|---|---|---|---|---|---|
| P0 | #76 | 기반 | 스키마 마이그레이션(Flyway) 도입 | M | - |
| P1 | #77 | 도메인 예외 | 대조 기간(window) 과 거래 시각 도입 | M | P0 |
| P2 | #83 | 도메인 예외 | 날짜 경계 유예와 보류(tentative) 표시 | M | P1 |
| P3 | #78 | 도메인 예외 | 취소·부분취소 순액 대조 (`NET` 전략) | M | P0 |
| P9 | #80 | 운영 안전 | Job 재실행 시 이력 보존 (삭제 대신 대체) | M | P0 |
| P4 | #84 | 도메인 예외 | 불일치 연속 추적과 자동 해소 | L | P1, P9 |
| P5 | #79 | 자동화 | 업로드 중복 방지 (파일 해시) | S | P0 |
| P6 | #85 | 자동화 | 원천 수집 어댑터 (PortOne API, 내부 주문) + 수집 완전성 검증 | L | P1, P5 |
| P7 | #86 | 자동화 | 기간 기반 정기 대조 (자동 수집 → 대조 → 자동 해소) | M | P4, P6 |
| P8 | #82 | 알림 | 알림 채널과 규칙 (Slack, 메일) + 운영 지표 | M | P0 (P4·P7 이후 규칙 추가) |
| P10 | #81 | 감사 대응 | 처리 사유 코드와 결과 CSV 내보내기 | M | P0 |
| P11 | #87 | 운영 | 원천 데이터 보존 기간과 정리 | S | P6, P9 |

```
P0 ──▶ P1, P3, P5, P8, P9, P10   (P0 이후 서로 독립)
P1 ──▶ P2
P1 + P9 ──▶ P4
P1 + P5 ──▶ P6
P4 + P6 ──▶ P7
P6 + P9 ──▶ P11
P8 : P4 이후 "자동 해소 실패", P7 이후 "정기 실행 누락" 규칙 추가
```

동시에 진행할 수 있는 묶음: P0 이후 `P1`·`P3`·`P5`·`P8`·`P9`·`P10` 은 서로 파일이 거의 겹치지 않는다.

### 2.1 실무 기준 재검토로 보완한 것

1차 설계(P1~P8)는 "정확한 대조를 매일 자동으로" 에 집중했다. 실제 운영(정산·회계팀이 매일 쓰고, 감사에 대응하고, 데이터가 계속 쌓이는 환경)을 기준으로 다시 보니 아래가 빠져 있었다.

| 빠진 점 | 실무에서 생기는 일 | 보완 |
|---|---|---|
| 스키마 변경을 `ddl-auto: update` 에 맡김 | M6 은 컬럼 13개·테이블 2개를 바꾼다. 운영 DB 에서 자동 DDL 은 되돌릴 수 없고, NOT NULL·UNIQUE 추가 시 기존 데이터 때문에 실패해도 앱은 계속 뜬다 | **P0** Flyway 를 M6 의 선행 조건으로 올림 (1차 설계에서는 "검토 권장" 이었음) |
| `force=true` 재실행이 기존 Job·불일치·**처리 이력까지 삭제** (`JobCleanup`) | 사람이 IGNORED 로 처리한 사유와 처리자가 사라진다. "상태 변경은 이력을 남긴다" 불변식과 충돌하고, P4 의 scope 연쇄(직전 Job)가 끊긴다 | **P9** 재실행은 기존 Job 을 `SUPERSEDED` 로 남기고 새 Job 이 처리 상태를 이어받음 (ADR-014) |
| IGNORED 의 사유가 자유 메모(선택)뿐 | "왜 무시했는가" 를 집계할 수 없고, 감사에서 소명이 어렵다. 매일 반복되는 사유를 규칙으로 바꿀 근거도 없다 | **P10** 사유 코드 필수화 |
| 결과를 밖으로 꺼낼 방법이 없음 | 정산·회계팀은 결과를 엑셀로 받아 공유·보관한다. API JSON 만으로는 업무가 이어지지 않는다 | **P10** 불일치·처리 이력 CSV 내보내기 (1차 설계에서는 제외였음) |
| 수집한 데이터가 "전부" 인지 확인하지 않음 | API 페이지 누락·폴더 파일 일부 복사가 있어도 대조는 정상 실행되고, 빠진 거래가 전부 `MISSING_*` 로 쏟아진다 (원인이 수집인데 결과는 불일치로 보임) | **P6** 수집 완전성 검증 (건수·합계 control total) |
| 원천 행이 매일 쌓이기만 함 | P6·P7 로 매일 수집하면 `source_*` 가 무한히 커지고 청크 쿼리·인덱스가 느려진다. 개인정보 최소 보관 원칙에도 어긋난다 | **P11** 보존 기간 지난 원천 행 정리 (결과·이력은 유지) |
| 알림 외 운영 상태를 볼 수단이 없음 | Job 이 점점 느려지거나 OPEN 이 서서히 쌓이는 추세는 임계치 알림으로 못 잡는다 | **P8** 에 Micrometer 지표 노출 추가 |

---

## 3. 이슈별 설계

### P0. 스키마 마이그레이션(Flyway) 도입 — 구현 완료 (#76)

**문제**: 지금은 `ddl-auto: update` 다. M6 은 기존 테이블에 컬럼을 더하고(기본값·NOT NULL 포함), UNIQUE 를 새로 건다(`upload_batch.content_hash`, `scheduled_run.run_date`). 자동 DDL 은
- 실패해도 앱이 그대로 떠서 "컬럼은 없는데 코드는 쓰는" 상태가 된다
- 컬럼 삭제·이름 변경·기존 행 채우기(backfill)를 못 한다
- 어느 버전의 스키마가 운영에 적용됐는지 기록이 없다

**설계**
- `flyway-core` + `flyway-mysql` 추가, `src/main/resources/db/migration`
- `V1__baseline.sql`: 지금 엔티티가 만드는 스키마를 그대로 덤프(인덱스·UNIQUE 포함, ADR-005·#15 의 인덱스 이름 유지)
  - 이미 `ddl-auto` 로 만든 DB 는 `baseline-on-migrate=true`, `baseline-version=1` 로 V1 을 건너뛴다
- `ddl-auto: validate` 로 전환 → 엔티티와 스키마가 다르면 **앱이 뜨지 않는다**
- 테스트(H2): 같은 마이그레이션을 H2 `MODE=MySQL` 로 돌린다. H2 와 문법이 갈리는 구문이 있으면 `db/migration/{vendor}` 로 나눈다
- 이후 M6 의 모든 스키마 변경은 `V2__...` 부터 이슈 하나당 파일 하나

**테스트**: 빈 DB → 마이그레이션 → `validate` 통과, 기존 테스트 전부 통과(회귀).

---

### P1. 대조 기간(window) 과 거래 시각 도입 — 구현 완료 (#77)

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

### P2. 날짜 경계 유예와 보류(tentative) 표시 — 구현 완료 (#83)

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

### P3. 취소·부분취소 순액 대조 (`NET` 전략) — 구현 완료 (#78)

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

### P4. 불일치 연속 추적과 자동 해소 — 구현 완료 (#84)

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

- **P9 와의 관계**: `force` 재실행으로 대체된(`SUPERSEDED`) Job 은 "직전 성공 Job" 후보에서 뺀다. 대체한 새 Job 이 P9 에서 처리 상태를 이미 이어받았으므로, scope 연쇄는 새 Job 으로 이어진다. 이어받기 규칙(같은 키·같은 유형만)은 P9 와 같은 코드를 쓴다

**왜 "직전 성공 Job" 하나만 보나**: 여러 Job 을 거슬러 올라가면 순서·경쟁 조건이 복잡해진다. 직전 하나와만 비교해도 매일 실행이면 연쇄로 이어진다.

**결정성**: 대조 판정 자체는 바뀌지 않는다. 자동 해소는 판정 이후의 **상태 관리** 이고, 입력(두 Job 의 결과)만으로 정해진다.

---

### P5. 업로드 중복 방지 (파일 해시) — 구현 완료 (#79)

**문제**: 같은 파일을 두 번 올리면 배치가 두 개 생기고, Job 도 다른 키로 두 번 돈다.

**설계**
- 업로드 시 파일 바이트의 SHA-256 을 계산해 `upload_batch.content_hash` 에 저장
- `UNIQUE(type, content_hash)` 로 최종 방어 (ADR-005 와 같은 방식)
- 같은 해시가 있으면 새로 적재하지 않고 **기존 배치를 돌려준다** (HTTP 200, `reused: true`). 새로 적재하면 201
- `force=true` 면 그래도 적재하고, 그 배치의 `content_hash` 는 NULL 로 둔다 (MySQL UNIQUE 는 NULL 을 여러 개 허용 → 의도한 중복만 통과)
- 매핑(`mapping`)이 다르면 같은 파일이라도 결과가 다르다 → 해시 입력 = 파일 바이트 + 정규화한 매핑 JSON

---

### P6. 원천 수집 어댑터 (PortOne API, 내부 주문) — 구현 완료 (#85)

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
- **수집 완전성 검증 (control total)**: 수집이 덜 됐는데 대조가 돌면, 빠진 거래가 모두 `MISSING_*` 로 나와 원인(수집 누락)이 결과(불일치 급증)로 둔갑한다. 그래서 적재 전에 원천이 말하는 건수·합계와 실제로 받은 건수·합계를 맞춘다
  - PortOne: 목록 API 가 주는 전체 건수(`totalCount` 등, 응답에 있을 때)와 받은 행 수 비교. 페이지 반복 중 건수가 바뀌면(수집 중 새 결제 발생) 처음부터 다시 받는다(최대 2회)
  - DropFolder: 같은 이름의 통제 파일(`orders_20261206.csv` + `orders_20261206.ctl`, 내용 `rows=…,amount_sum=…`)이 있으면 비교한다. 통제 파일이 없으면 검증 없이 적재하되 배치에 `verified=false` 를 남긴다 (설정 `recon.ingest.require-control-file=true` 면 적재 거부)
  - 다르면 **배치를 만들지 않고** 수집 실패로 끝낸다 (부분 적재 없음과 같은 원칙). 실패 사유는 P7 의 `scheduled_run.last_error`, P8 의 `INGEST_FAILED` 알림으로 이어진다
  - `upload_batch` 에 `expected_rows`, `expected_amount_sum`, `verified` 추가. CSV 수동 업로드는 `verified=null`(해당 없음)
- 테스트: 외부 API 는 `MockRestServiceServer` 로 대체 (네트워크 없이 `./gradlew test` 통과)

**보안**: API 키는 `.env` 에만. 로그에 요청 헤더·키를 남기지 않는다. 받은 개인정보(구매자 이름·연락처)는 대조에 필요 없으므로 **적재하지 않는다**.

---

### P7. 기간 기반 정기 대조 — 구현 완료 (#86)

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

### P8. 알림 채널과 규칙 — 구현 완료 (#82)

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
  | `INGEST_FAILED` | P6 이후. 수집 실패(재시도 소진, 완전성 검증 불일치) |
  | `CARRY_OVER_FAILED` | P4 이후. 자동 해소·이어받기 리스너 실패 (Job 은 성공이지만 상태가 안 넘어감) |
- 이벤트는 `@TransactionalEventListener(AFTER_COMMIT)` + 비동기. 알림 실패가 Job 에 영향을 주지 않는다
- 중복 방지: `notification_log UNIQUE(rule, job_id)` → 같은 Job 에 같은 알림은 한 번만 (Job 이 없는 `RUN_MISSED`·`INGEST_FAILED` 는 `job_id` 대신 대상 날짜를 키로 쓴다: `UNIQUE(rule, target_key)`)
- 메시지에는 건수·금액·Job 링크만 넣는다. 매칭 키나 개인정보는 넣지 않는다
- **운영 지표 (Micrometer)**: 알림은 임계치를 넘는 순간만 잡는다. 추세는 지표로 본다
  - `recon.job.duration`(Timer, tag: mode·strategy·result), `recon.job.mismatches`(Gauge/Counter, tag: type), `recon.mismatch.open`(Gauge, 보류 제외), `recon.ingest.rows`(Counter, tag: type·origin)
  - `micrometer-registry-prometheus` + `/actuator/prometheus`. 노출은 설정으로 켜고(기본 꺼짐), 켜면 ADMIN 인증 또는 관리 포트(`management.server.port`) 분리
  - 지표 태그에 매칭 키·사용자 이름을 넣지 않는다 (카디널리티·개인정보)

---

### P9. Job 재실행 시 이력 보존 (삭제 대신 대체) — 구현 완료 (#80)

**문제**: 지금 `force=true` 는 `JobCleanup.deleteJob` 으로 기존 Job 과 불일치, **상태 변경 이력, AI 분석까지 지우고** 다시 계산한다.
- 사람이 IGNORED 로 처리한 결과·사유·처리자가 흔적 없이 사라진다 (감사 대응 불가, "이력을 남긴다" 불변식 위반)
- 재실행 후 같은 불일치를 사람이 처음부터 다시 처리해야 한다
- P4 의 scope 연쇄에서 직전 Job 이 사라져 이어받기가 끊긴다

**설계**
- `JobStatus` 에 `SUPERSEDED` 추가. `reconciliation_job.superseded_by_job_id` (nullable)
- `force=true` 흐름
  1. 기존 Job 을 `SUPERSEDED` 로 바꾸고 `active_key = NULL` (지금 FAILED 와 같은 방식 → 새 Job 이 같은 키로 들어올 수 있음)
  2. 새 Job 을 실행한다 (판정은 지금과 같음 → 결정성 유지)
  3. 성공하면 같은 키·같은 유형의 불일치는 기존 처리 상태를 **이어받는다** (메모 `Job #M 재실행에서 이어받음`, `actor_type=SYSTEM`). 유형이 바뀌었거나 새로 생긴 키는 `OPEN`
  4. 기존 Job 에만 있던 키(재실행으로 사라진 불일치)는 기존 Job 쪽에 그대로 남는다 — 새 Job 결과에는 없으므로 별도 처리 불필요
  - 3 의 이어받기는 한 트랜잭션(전부 또는 전무). 새 Job 이 실패하면 기존 Job 을 `SUCCESS` 로 되돌리고 `active_key` 를 복구한다 (재실행 실패가 기존 결과를 잃게 하지 않음). 서버가 중간에 죽은 경우는 `JobRecovery` 가 시작할 때 같은 복구를 한다
- Job 조회·대시보드·불일치 목록 기본값은 `SUPERSEDED` 제외. `includeSuperseded=true` 로 볼 수 있음
- 기존 `JobCleanup` 은 **삭제 API 용으로만** 남기고 ADMIN 전용 + 확인 파라미터(`confirm=jobId`)를 요구한다

**결정성**: 판정은 바뀌지 않는다. 이어받기는 P4 와 같은 상태 관리 단계다.

**테스트**: IGNORED 처리 후 force 재실행 → 새 Job 의 같은 키가 IGNORED, 이력 2건(사람 + 시스템). 기존 Job·이력 보존. 재실행 실패 시 기존 Job 이 SUCCESS 로 복구.

---

### P10. 처리 사유 코드와 결과 CSV 내보내기 — 구현 완료 (#81)

**문제**
- IGNORED 의 근거가 자유 메모(선택)뿐이라 "무엇 때문에 무시했는지" 를 집계하거나 감사에서 소명하기 어렵다. 매일 같은 사유로 무시되는 건을 규칙(예: 테스트 주문 제외)으로 바꿀 근거도 없다
- 결과를 업무 담당자(정산·회계)에게 넘길 방법이 화면·JSON 뿐이다

**설계 — 사유 코드**
- `MismatchReason` enum: `TIMING`(시차, 다음 날 해소 예상), `TEST_ORDER`(테스트·내부 거래), `MANUAL_ADJUSTED`(수기 정정 완료), `KNOWN_ISSUE`(알려진 시스템 이슈), `DUPLICATE_SOURCE`(원천 중복 적재), `OTHER`
  - 코드 목록은 enum 으로 고정 (집계 일관성). 회사별 확장은 다음 단계
- `IGNORED` 로 바꿀 때 `reason` **필수**, `OTHER` 면 `memo` 필수. `RESOLVED` 는 선택
- `mismatch.reason`, `mismatch_status_history.reason` 추가. 일괄 변경도 같은 규칙(하나라도 어기면 전체 거부 — 전부 또는 전무)
- P4·P9 의 자동 이어받기는 `reason` 도 함께 이어받는다
- 대시보드에 "사유별 IGNORED 건수" 추가 (규칙화 후보 찾기)
- 기존 데이터: 마이그레이션에서 기존 IGNORED 는 `reason = OTHER` 로 채운다 (P0)

**설계 — CSV 내보내기**
- `GET /api/jobs/{id}/mismatches/export` — 목록 API 와 **같은 필터**, 열: 키·유형·상태·사유·메모·처리자·처리 시각·A/B 금액·차이·`diff_detail` 요약
- `GET /api/mismatch-history/export?from&to` — 기간의 상태 변경 이력 (감사용, 처리자·actor_type 포함)
- 대용량: `StreamingResponseBody` + JDBC 커서(fetch size)로 메모리에 다 올리지 않는다. UTF-8 BOM 을 붙여 엑셀에서 한글이 깨지지 않게 한다
- 수식 주입 방지: 값이 `= + - @` 로 시작하면 앞에 `'` 를 붙인다 (CSV injection)
- 권한: USER 도 내보내기 가능(조회 권한과 같음). 내보내기 요청은 로그에 남긴다(누가, 어떤 Job, 몇 건)

**테스트**: 사유 없이 IGNORED → 400, 일괄 중 하나라도 위반 → 전체 미변경. 내보내기 건수 = 같은 필터 목록 건수, 수식 문자 이스케이프.

---

### P11. 원천 데이터 보존 기간과 정리 — 구현 완료 (#87)

**문제**: P6·P7 로 매일 수집하면 `source_payment` / `source_order` 가 계속 쌓인다. 대조가 끝난 원천 행은 재실행 외에는 다시 읽지 않는데, 테이블이 커질수록 적재·청크 쿼리·인덱스가 느려지고 개인정보 최소 보관 원칙에도 어긋난다.

**설계**
- 설정 `recon.retention.source-days` (기본 꺼짐, 운영 제안 90일)
- 매일 정리 작업: `created_at` 이 보존 기간을 넘은 배치의 **원천 행만** 삭제한다
  - `upload_batch`(메타·해시·건수), `reconciliation_job`, `mismatch`, 처리 이력은 **남긴다** (결과와 감사 근거는 유지)
  - 배치에 `purged_at` 기록. 정리된 배치로 Job 재실행 요청 → 409 (`원천 데이터가 보존 기간이 지나 정리됨`)
  - 단, 그 배치를 쓰는 Job 에 `OPEN` 불일치가 남아 있으면 정리하지 않는다 (처리 중 근거 보존)
- 삭제는 `DELETE ... WHERE batch_id = ? LIMIT 10000` 반복 → 긴 락·큰 undo 로그 방지
- 정리 결과(배치 수, 행 수)를 로그와 P8 지표로 남긴다
- 다중 서버: P7 과 같이 날짜별 UNIQUE 행으로 한 대만 실행

**테스트**: 기간 경계(정확히 N일), OPEN 남은 배치 보존, 정리 후 재실행 409, 결과·이력 유지.

---

## 4. 스키마 변경 요약

| 테이블 | 추가 컬럼 | 이슈 |
|---|---|---|
| (전체) | Flyway `V1__baseline` + 이슈마다 `V{n}__*.sql`, `ddl-auto: validate` | P0 |
| `reconciliation_job` | `period_from`, `period_to`, `grace_minutes`, `scope_key`, `out_of_period_a/b`, `tentative_count`, `superseded_by_job_id` (+ status `SUPERSEDED`) | P1, P2, P4, P9 |
| `mismatch` | `tentative`, `tentative_reason`, `first_seen_job_id`, `reason` | P2, P4, P10 |
| `mismatch_status_history` | `actor_type`, `reason` | P4, P10 |
| `source_payment` / `source_order` | `cancel_amount` / `refund_amount` (기본 0) | P3 |
| `upload_batch` | `content_hash`, `origin`, `period_from`, `period_to`, `expected_rows`, `expected_amount_sum`, `verified`, `purged_at` | P5, P6, P11 |
| 새 테이블 | `scheduled_run`, `notification_log` | P7, P8 |

모든 변경은 P0 이후 Flyway 마이그레이션 파일로 적용한다. `ddl-auto: update` 에 맡기지 않는다.

## 5. 관련 ADR (제안)

- [ADR-011](wiki-pages/wiki-8-adr.md#adr-011-날짜-경계는-넓게-읽고-대표-시각으로-한-날짜에만-보고한다): 날짜 경계는 넓게 읽고 대표 시각으로 한 날짜에만 보고한다
- [ADR-012](wiki-pages/wiki-8-adr.md#adr-012-불일치는-job-단위로-두고-같은-scope-의-직전-job-과-이어-본다): 불일치는 Job 단위로 두고 같은 scope 의 직전 Job 과 이어 본다
- [ADR-013](wiki-pages/wiki-8-adr.md#adr-013-외부-수집은-csv-업로드와-같은-적재-경로를-쓴다): 외부 수집은 CSV 업로드와 같은 적재 경로를 쓴다
- [ADR-014](wiki-pages/wiki-8-adr.md#adr-014-job-재실행은-삭제하지-않고-대체한다): Job 재실행은 삭제하지 않고 대체한다

## 6. 이번 범위에서 하지 않는 것

| 항목 | 지금 빼는 이유 | 다시 볼 때 |
|---|---|---|
| 정산 대사(주문 ↔ 결제 ↔ PG 정산·입금 3-way) | 입금 데이터 원천과 수수료 규칙이 회사마다 달라 설계 입력이 없다. 2-way 가 안정된 뒤가 순서 | M7 1순위 후보 |
| 여러 PG 동시 지원 | P6 의 `SourceFetcher` 로 구조는 열어 둔다. 매칭 키·상태 매핑이 PG 마다 달라 별도 설계 필요 | M7 |
| 담당자 지정·코멘트 스레드·SLA | P10 의 사유 코드와 P4 의 `first_seen_job_id`(며칠째)로 최소한의 처리 추적은 된다 | 운영 인원이 2명 이상이 될 때 |
| 역할 세분화(처리 담당 / 조회 / 관리자), 4-eyes 승인 | 지금은 ADMIN(전부) / USER(조회+내보내기) 두 단계. 금액이 큰 IGNORED 의 승인 절차는 회사 내부 통제 규정에 따름 | 감사 요구가 생길 때 |
| 개인정보 마스킹 정책 | P6 는 개인정보를 적재하지 않고, P11 로 원천 보관 기간을 줄인다. CSV 업로드 쪽 마스킹은 별도 | M7 |
| 웹 화면에서의 업로드·Job 실행, Job 비동기 실행 + 진행률 | P7 이후 일상 운영은 정기 실행이라 수동 실행 빈도가 낮다 | 수동 재실행이 잦아질 때 |
| 엑셀(xlsx) 서식 파일 | CSV(UTF-8 BOM) 로 엑셀에서 열 수 있다 (P10) | 요청 시 |

이것들은 M6 이 끝난 뒤 다음 단계로 다시 정리한다.
