> GitHub 위키를 2026-12-12 에 옮긴 사본이다. 작성 당시 내용이라 이후 변경(M5, M6)은 빠져 있을 수 있다. 현재 상태는 [프로젝트 전체 기록](../PROJECT-RECORD.md)을 본다.

# 5. ERD & 테이블 설계

## 현재 ERD (V1 ~ V12, 테이블 13개)

실선은 DB 외래 키, 점선은 값으로만 연결한다(외래 키 없음). 전체 컬럼 정의는 `src/main/resources/db/migration` 이 원본이다.

```mermaid
erDiagram
    upload_batch ||--o{ source_payment : "batch_id"
    upload_batch ||--o{ source_order : "batch_id"
    upload_batch ||--o{ reconciliation_job : "payment / order batch"
    reconciliation_job ||--o{ mismatch : "job_id"
    mismatch ||..o{ mismatch_status_history : "mismatch_id"
    mismatch ||..o| mismatch_ai_analysis : "mismatch_id"
    reconciliation_job ||..o{ mismatch_group_label : "job_id"
    reconciliation_job ||..o| job_ai_summary : "job_id"
    reconciliation_job ||..o{ notification_log : "job_id"
    reconciliation_job |o..o| scheduled_run : "job_id"

    upload_batch {
        bigint id PK
        string type "PAYMENT, ORDER"
        string content_hash "UNIQUE(type, content_hash)"
        string origin "CSV 또는 수집"
        date period_from
        date period_to
        datetime purged_at "원천 정리 시각"
    }
    source_payment {
        bigint batch_id FK
        string payment_id
        string merchant_uid
        bigint amount
        bigint cancel_amount
        string status
        datetime paid_at
    }
    source_order {
        bigint batch_id FK
        string order_no
        bigint total_amount
        bigint refund_amount
        string status
        datetime ordered_at
    }
    reconciliation_job {
        bigint id PK
        string status "PENDING RUNNING SUCCESS FAILED SUPERSEDED"
        string strategy
        string active_key "UNIQUE"
        date period_from
        date period_to
        int grace_minutes
        string scope_key
        bigint superseded_by_job_id
    }
    mismatch {
        bigint id PK
        bigint job_id FK
        string match_key "UNIQUE(job_id, match_key)"
        string type
        string status
        string reason
        boolean tentative
        bigint first_seen_job_id
    }
    mismatch_status_history {
        bigint mismatch_id
        string from_status
        string to_status
        string actor_type "USER, SYSTEM"
        string reason
    }
    mismatch_ai_analysis {
        bigint mismatch_id "UNIQUE"
        string recommendation
        string confidence
    }
    mismatch_group_label {
        bigint job_id "UNIQUE(job_id, group_key)"
        string group_key
        string name
    }
    job_ai_summary {
        bigint job_id "UNIQUE"
        string headline
    }
    notification_log {
        string rule "UNIQUE(rule, job_id)"
        bigint job_id
        string status
    }
    scheduled_run {
        date run_date "UNIQUE"
        string status
        bigint job_id
        int attempts
    }
    retention_run {
        date run_date PK
        int batches
        bigint deleted_rows
    }
    app_user {
        string username "UNIQUE"
        string role "ADMIN, USER"
    }
```

---

# 초기 설계 (#3, 당시 기록)

## ERD
```mermaid
erDiagram
    upload_batch ||--o{ source_payment : "batch_id"
    upload_batch ||--o{ source_order : "batch_id"
    upload_batch ||--o{ reconciliation_job : "payment_batch_id"
    upload_batch ||--o{ reconciliation_job : "order_batch_id"
    reconciliation_job ||--o{ mismatch : "job_id"
    mismatch ||..o{ mismatch_status_history : "mismatch_id (논리 참조)"

    upload_batch {
        bigint id PK
        enum type
        varchar file_name
        int total_rows
        int valid_rows
        int error_rows
        datetime created_at
    }
    source_payment {
        bigint id PK
        bigint batch_id FK
        varchar payment_id
        varchar merchant_uid "매칭 키"
        bigint amount
        varchar status
        datetime paid_at
        int row_no
    }
    source_order {
        bigint id PK
        bigint batch_id FK
        varchar order_no "매칭 키"
        bigint total_amount
        varchar status
        datetime ordered_at
        int row_no
    }
    reconciliation_job {
        bigint id PK
        bigint payment_batch_id FK
        bigint order_batch_id FK
        varchar strategy
        varchar job_key
        varchar active_key UK
        enum status
        datetime started_at
        datetime finished_at
        int total_a
        int total_b
        int excluded_a
        int excluded_b
        int missing_in_a_count
        int missing_in_b_count
        int duplicate_count
        int value_diff_count
        varchar error_message
        datetime created_at
    }
    mismatch {
        bigint id PK
        bigint job_id FK
        varchar match_key
        enum type
        enum status
        varchar diff_detail
        varchar resolved_by
        datetime resolved_at
        varchar memo
        datetime created_at
    }
    mismatch_status_history {
        bigint id PK
        bigint mismatch_id
        enum from_status
        enum to_status
        varchar changed_by
        varchar memo
        datetime changed_at
    }
    app_user {
        bigint id PK
        varchar username UK
        varchar password
        enum role
        datetime created_at
    }
```

## 테이블 목록

### upload_batch (업로드 이력)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | bigint | PK | |
| type | enum (문자열 저장) | NOT NULL | PAYMENT / ORDER |
| file_name | varchar(255) | NOT NULL | 원본 파일명 |
| total_rows | int | NOT NULL | 전체 행 수 |
| valid_rows | int | NOT NULL | 저장된 행 수 |
| error_rows | int | NOT NULL | 오류로 건너뛴 행 수 |
| created_at | datetime(6) | NOT NULL | 업로드 시각 |

### source_payment (A: 결제 내역)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | bigint | PK | |
| batch_id | bigint | FK → upload_batch.id, NOT NULL | 어느 업로드의 행인지 |
| payment_id | varchar(100) | NOT NULL | 결제 식별자 |
| merchant_uid | varchar(100) | NOT NULL | 매칭 키 |
| amount | bigint | NOT NULL | 결제 금액 |
| status | varchar(20) | NOT NULL | paid / cancelled / ready / failed |
| paid_at | datetime(6) | NOT NULL | 결제 일시 |
| row_no | int | NOT NULL | CSV 행 번호 |

### source_order (B: 주문)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | bigint | PK | |
| batch_id | bigint | FK → upload_batch.id, NOT NULL | |
| order_no | varchar(100) | NOT NULL | 매칭 키 |
| total_amount | bigint | NOT NULL | 주문 금액 |
| status | varchar(20) | NOT NULL | PAID / CANCELED / PENDING |
| ordered_at | datetime(6) | NOT NULL | 주문 일시 |
| row_no | int | NOT NULL | CSV 행 번호 |

### reconciliation_job (대조 Job)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | bigint | PK | |
| payment_batch_id | bigint | FK → upload_batch.id, NOT NULL | 대조한 결제 업로드 |
| order_batch_id | bigint | FK → upload_batch.id, NOT NULL | 대조한 주문 업로드 |
| strategy | varchar(50) | NOT NULL | EXACT / AMOUNT_ONLY |
| job_key | varchar(100) | | 같은 요청(결제 배치+주문 배치+전략)을 식별하는 값 |
| active_key | varchar(100) | UNIQUE | 진행 중·성공 Job 의 중복 방지 키 (FAILED 면 NULL) |
| status | enum (문자열 저장) | NOT NULL | PENDING / RUNNING / SUCCESS / FAILED |
| started_at, finished_at | datetime(6) | | 실행 시작·종료 시각 |
| total_a, total_b | int | NOT NULL | 대조 범위 안의 행 수 |
| excluded_a, excluded_b | int | NOT NULL | 범위 밖으로 제외한 행 수 |
| missing_in_a_count, missing_in_b_count, duplicate_count, value_diff_count | int | NOT NULL | 유형별 불일치 건수(요약) |
| error_message | varchar(1000) | | 실패 사유 |
| created_at | datetime(6) | NOT NULL | |

### mismatch (불일치 결과)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | bigint | PK | |
| job_id | bigint | FK → reconciliation_job.id, NOT NULL | |
| match_key | varchar(100) | NOT NULL | 매칭 키 |
| type | enum (문자열 저장) | NOT NULL | MISSING_IN_A / MISSING_IN_B / DUPLICATE / VALUE_DIFF |
| status | enum (문자열 저장) | NOT NULL | OPEN / RESOLVED / IGNORED |
| diff_detail | varchar(2000) | | 필드별 A/B 값(JSON 문자열) |
| resolved_by | varchar(50) | | 처리자 |
| resolved_at | datetime(6) | | 처리 시각 |
| memo | varchar(500) | | 처리 메모 |
| created_at | datetime(6) | NOT NULL | 발견 시각 |

### mismatch_status_history (상태 변경 이력)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | bigint | PK | |
| mismatch_id | bigint | NOT NULL (FK 없음) | 대상 불일치. ID 만 저장하는 논리 참조 |
| from_status, to_status | enum (문자열 저장) | NOT NULL | 변경 전·후 상태 |
| changed_by | varchar(50) | NOT NULL | 변경한 사용자 |
| memo | varchar(500) | | |
| changed_at | datetime(6) | NOT NULL | |

### app_user (사용자)
| 컬럼 | 타입 | 제약 | 설명 |
|---|---|---|---|
| id | bigint | PK | |
| username | varchar(30) | UNIQUE, NOT NULL | 아이디 |
| password | varchar(100) | NOT NULL | BCrypt 해시 |
| role | enum (문자열 저장) | NOT NULL | USER / ADMIN |
| created_at | datetime(6) | NOT NULL | |

## 인덱스 설계
직접 선언한 인덱스만 적었다. (PRIMARY 인덱스는 생략)

FK 컬럼의 인덱스는 따로 선언하지 않았다. `reconciliation_job` 의 `payment_batch_id`, `order_batch_id` 는 MySQL 이 FK 를 만들 때 자동으로 인덱스를 붙였고(이름이 `FK...` 로 시작), `source_payment`·`source_order` 의 `batch_id` 와 `mismatch` 의 `job_id` 는 아래 복합 인덱스의 맨 앞 컬럼이 그 역할을 한다.

| 테이블 | 인덱스 | 컬럼 | 이유 | 도입 |
|---|---|---|---|---|
| source_payment | idx_payment_batch_key | (batch_id, merchant_uid) | 대조할 때 배치 단위로 읽고 매칭 키로 묶기 위해 | #3 |
| source_order | idx_order_batch_key | (batch_id, order_no) | 위와 같은 이유 (주문 쪽) | #3 |
| reconciliation_job | idx_job_key | (job_key) | 같은 요청의 기존 Job 을 빠르게 찾기 위해 | #3 |
| mismatch | uq_mismatch_job_key | (job_id, match_key) UNIQUE | 한 Job 에서 키 하나당 불일치 1건만 저장 | #3 |
| mismatch | idx_mismatch_job_type | (job_id, type) | Job 별 유형 필터·집계 (목록, 대시보드) | #3 |
| mismatch | idx_mismatch_job_status | (job_id, status) | Job 별 상태 필터·집계 | #3 |
| reconciliation_job | uq_job_active_key | (active_key) UNIQUE | 같은 요청의 Job 이 동시에 둘 이상 생기지 않게 하는 최종 방어 | #16 |
| mismatch_status_history | idx_history_mismatch | (mismatch_id) | 불일치 한 건의 변경 이력 조회 | #19 |
| app_user | uq_app_user_username | (username) UNIQUE | 아이디 중복 방지, 로그인 조회 | #21 |

## 제약조건 설계
| 제약 | 목적 |
|---|---|
| UNIQUE(job_id, match_key) | 키 하나당 불일치 1건 보장. 유형은 우선순위로 하나만 정해지므로 type 은 넣지 않았다 (ADR-003) |
| UNIQUE(active_key) | 같은 요청의 Job 이 동시에 실행되거나 중복 저장되는 것을 막는다 (멱등성, ADR-005) |
| FK (batch_id, job_id 등) | 업로드·Job 과 하위 데이터의 연결 보장 |

## 변경 이력
| 이슈 | 변경 |
|---|---|
| #3 | 최초 설계: upload_batch, source_payment, source_order, reconciliation_job, mismatch 와 초기 인덱스 6개 |
| #16 | reconciliation_job 에 active_key, uq_job_active_key 추가 (멱등성) |
| #19 | mismatch_status_history 추가 |
| #21 | app_user 추가 |

## mismatch 상태 전이 (#19)

| 현재 \ 변경 | OPEN | RESOLVED | IGNORED |
|---|---|---|---|
| OPEN | 불가 (같은 상태) | 가능 | 가능 |
| RESOLVED | 가능 (재오픈) | 불가 | 불가 |
| IGNORED | 가능 (재오픈) | 불가 | 불가 |

- 허용되지 않는 전이는 400 이고 이력이 남지 않는다.
- `RESOLVED ↔ IGNORED` 로 바로 바꿀 수 없고, 반드시 `OPEN` 으로 재오픈한 뒤 다시 판단한다.
- 변경하면 처리자(로그인 사용자), 처리 시각, 메모를 기록하고 `mismatch_status_history` 에 건마다 이력이 남는다. 재오픈하면 처리자/처리 시각이 비워진다.
- 일괄 변경은 전부 또는 전무: 하나라도 규칙에 어긋나면 아무것도 바뀌지 않는다. 한 번에 최대 건수가 정해져 있다.
