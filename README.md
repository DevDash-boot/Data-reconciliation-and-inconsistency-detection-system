# Recon — 결제·주문 데이터 대조 및 불일치 탐지 시스템

> 외부 결제 내역(PortOne)과 내부 주문 DB를 대조해 **누락·중복·값 불일치**를 찾아내고, 처리 상태까지 관리하는 백엔드 시스템입니다.
> 100만 건 규모를 목표로 **정확성을 정답 데이터로 검증**하고, **성능 개선 과정을 수치로 기록**했습니다.

## 1. 문제와 해결

결제 시스템(PG사)과 주문 시스템은 따로 움직여서 데이터가 어긋날 수 있습니다. (결제는 됐는데 주문이 없다, 같은 결제가 두 번 기록됐다, 금액이 다르다…)
수작업으로 비교하면 놓치기 쉽고, 건수가 늘면 불가능해집니다.

Recon 은 두 CSV 를 업로드하면 매칭 키(`merchant_uid = order_no`) 기준으로 자동 대조해 불일치를 유형별로 분류하고,
`OPEN → RESOLVED / IGNORED` 로 처리 상태를 관리합니다.

## 2. 주요 기능

| 기능 | 설명 |
|---|---|
| CSV 업로드 | 결제/주문 CSV 파싱, 행 단위 검증(오류 행은 건너뛰고 리포트), BOM 처리 |
| 대조 엔진 | 매칭 키 기반, 범위 규칙(결제 ready/failed, 주문 PENDING 제외), `MatchingStrategy` 로 규칙 교체 |
| 불일치 분류 | `MISSING_IN_A`, `MISSING_IN_B`, `DUPLICATE`, `VALUE_DIFF` (키 하나당 1건, 우선순위 규칙) |
| Job 관리 | 실행 이력, **멱등성**(같은 요청 재사용 / force 재계산 / 동시 실행 방지), 서버 재시작 복구 |
| 대용량 처리 | JDBC batch 적재, 해시 파티션 **청크 처리**(메모리 1/N), 인덱스 분석 |
| 주기 대조 | `@Scheduled`, 최근 결제·주문 배치를 짝지어 대조 (기본 꺼짐, `recon.schedule.enabled`) |
| 조회/관리 | 필터 + 페이징 API, 상태 변경(전이 규칙, 일괄 변경, 이력), 화면 |
| 대시보드 | 유형별/상태별/일별 추이 (Chart.js) |
| 권한 | ADMIN / USER, 화면은 세션 로그인, API 는 HTTP Basic |
| AI 보조 (선택) | 불일치 원인 분석 등. 판정에는 쓰지 않고 제안만 한다 ([ADR-009](docs/wiki-pages/wiki-8-adr.md), [AI 보조 기능](docs/wiki-pages/wiki-11-ai.md)). 기본 꺼짐. 로컬 Ollama 로 무료 사용(기본) 또는 Claude API |

### 불일치 유형
| 유형 | 의미 |
|---|---|
| `MISSING_IN_A` | 주문은 있는데 결제 기록이 없다 |
| `MISSING_IN_B` | 결제됐는데 주문이 없다 |
| `DUPLICATE` | 한쪽에 같은 키가 2건 이상 |
| `VALUE_DIFF` | 키는 같지만 금액/상태가 다르다 (필드별 a/b 값을 JSON 으로 저장) |

## 3. 기술 스택

Java 21 · Spring Boot 4.1 · Spring Data JPA + JDBC · Spring Security · MySQL 8.0 · Docker Compose ·
Mustache + Bootstrap + Chart.js · JUnit 5 + AssertJ (+ Mockito)

## 4. 아키텍처

```
CSV 업로드 ────────────┐
[ingest] PortOne·폴더 ─┴▶ [upload] 파싱·검증 ─▶ upload_batch + source_payment / source_order  (JDBC batch)
                                                │              ▲ [retention] 보존 기간이 지난 원천 행 삭제
   POST /api/jobs ─┬─▶ [job] ReconciliationJobService
 [schedule] 매일 ──┘            │  기간·유예 → 범위 규칙 → ReconciliationEngine(MatchingStrategy)
                                │  IN_MEMORY : 전체 한 번에 / CHUNKED : CRC32 해시로 N 개 청크
                                ▼
                          mismatch (+ reconciliation_job 요약)
                                │ Job 성공
          ┌─────────────────────┼──────────────────────┐
          ▼                     ▼                      ▼
  직전 Job 과 이어 보기   [notification] 알림     [metrics] 지표
  (자동 해소·이어받기)

  [mismatch] 조회·상태 변경(이력)·CSV ─▶ [dashboard] 집계 ─▶ 화면 / API        [ai] 설명·분류·검색 보조(선택)
```

자세한 설계: [문서 색인](docs/README.md) · [아키텍처](docs/wiki-pages/wiki-4-architecture.md) · [ERD](docs/wiki-pages/wiki-5-erd.md) · [알고리즘](docs/wiki-pages/wiki-6-algorithm.md) · [ADR](docs/wiki-pages/wiki-8-adr.md)

## 5. 실행 방법

### 준비
- JDK 21
- MySQL 8.0: Docker(Docker Desktop) 또는 PC 에 설치한 MySQL
- 업로드·대조 실행·상태 처리는 화면(ADMIN)에서도 할 수 있습니다. 아래 순서는 API(curl) 기준입니다.

### 1) 설정 파일 만들기
```bash
git clone https://github.com/DevDash-boot/Data-reconciliation-and-inconsistency-detection-system.git
cd Data-reconciliation-and-inconsistency-detection-system
cp .env.example .env          # Windows PowerShell: Copy-Item .env.example .env
```
`.env` 에서 최소한 아래 값을 채웁니다. 이 파일은 Git 에 올라가지 않습니다.

| 키 | 설명 |
|---|---|
| `DB_PASSWORD` | MySQL `recon` 계정과 root 계정 비밀번호 (컨테이너를 **처음 만들 때** 이 값으로 초기화됨) |
| `DB_PORT` | 호스트에서 접속할 MySQL 포트. PC 에 다른 MySQL 이 3306 을 쓰고 있으면 `3308` 처럼 바꿉니다 |
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | 앱이 시작할 때 이 값으로 ADMIN 계정을 만듭니다 (둘 다 있을 때만) |
| `server.port` | 앱 포트. 기본 `8085` |

앱은 **실행 위치(작업 디렉터리)의 `.env`** 를 읽습니다(`spring.config.import`). 그래서 프로젝트 루트에서 실행해야 합니다.

### 2) DB 와 앱 실행
**Docker 없이 설치한 MySQL 을 쓰는 경우**: root 로 접속해 아래를 실행하고, `.env` 의 `DB_PORT` 를 설치한 MySQL 포트(보통 3306)로 맞춘 뒤 `docker compose` 줄은 건너뜁니다.
```sql
CREATE DATABASE recon CHARACTER SET utf8mb4;
CREATE USER 'recon'@'localhost' IDENTIFIED BY '<.env 의 DB_PASSWORD>';
GRANT ALL PRIVILEGES ON recon.* TO 'recon'@'localhost';
```

```bash
docker compose up -d          # MySQL 8.0 (컨테이너 이름 recon-mysql)
./gradlew bootRun             # http://localhost:8085
```
IntelliJ 에서는 `ReconApplication` 을 실행해도 됩니다. Run Configuration 의 **Working directory 가 프로젝트 루트**인지 확인하세요.

스키마는 앱이 시작할 때 Flyway 가 만듭니다(`src/main/resources/db/migration`). Hibernate 는 `ddl-auto: validate` 로 확인만 합니다.
- 빈 DB: `V1__baseline.sql` 부터 순서대로 적용합니다.
- 예전 `ddl-auto: update` 로 만든 DB: 처음 실행할 때 버전 1 로 기록만 하고(`baseline-on-migrate`) 데이터는 그대로 둡니다.
- 스키마를 바꿀 때는 적용된 파일을 고치지 말고 `V2__설명.sql` 처럼 새 파일을 추가합니다.

### 3) 로그인
브라우저에서 `http://localhost:8085` → `.env` 의 ADMIN 계정으로 로그인합니다.

| 계정 | 만드는 방법 | 할 수 있는 일 |
|---|---|---|
| ADMIN | `.env` 의 `ADMIN_*` (자동 생성) | 업로드, 대조 실행, 상태 변경 + 조회 |
| USER | 로그인 화면의 회원가입(`/signup`) | 조회만 (`GET /api/**`, 화면) |

화면: `/dashboard`(통계·최근 Job), `/upload`(ADMIN, CSV 업로드·대조 실행), `/jobs`(Job 이력), `/mismatches`(목록·상세 비교 표·상태 변경·이력), `/jobs/{id}/groups`(OPEN 불일치 패턴 묶기). 일반 사용자에게는 변경 버튼이 보이지 않습니다. 설계: [docs/design-web-ui.md](docs/design-web-ui.md)

### 4) 샘플 데이터로 대조해 보기
샘플 생성 (정답 `expected.properties` 가 함께 만들어집니다):
```bash
./gradlew generateSample -Psize=10000 -PoutDir=data/10k
```

**macOS / Linux / Git Bash**
```bash
AUTH='admin:비밀번호'          # .env 의 ADMIN_USERNAME:ADMIN_PASSWORD
curl -u "$AUTH" -F type=PAYMENT -F file=@data/10k/payments.csv localhost:8085/api/uploads   # → batchId
curl -u "$AUTH" -F type=ORDER   -F file=@data/10k/orders.csv   localhost:8085/api/uploads   # → batchId
curl -u "$AUTH" -X POST localhost:8085/api/jobs -H 'Content-Type: application/json' \
     -d '{"paymentBatchId":1,"orderBatchId":2,"strategy":"EXACT"}'
```

**Windows PowerShell** — `curl` 은 `Invoke-WebRequest` 의 별칭이라 **반드시 `curl.exe`** 를 씁니다(Windows 10 이상 기본 포함). JSON 은 따옴표가 깨지기 쉬워 파일로 보냅니다.
```powershell
# 프로젝트 루트에서. .env 의 ADMIN 계정을 읽어 둔다 (창을 새로 열면 다시 실행)
$envs = @{}; Get-Content .env | Where-Object { $_ -match '^\s*([^#=]+)=(.*)$' } | ForEach-Object { $envs[$Matches[1].Trim()] = $Matches[2].Trim() }; $auth = "$($envs['ADMIN_USERNAME']):$($envs['ADMIN_PASSWORD'])"

curl.exe -u $auth -F type=PAYMENT -F file=@data/10k/payments.csv localhost:8085/api/uploads
curl.exe -u $auth -F type=ORDER   -F file=@data/10k/orders.csv   localhost:8085/api/uploads

# 응답의 batchId 로 바꿔서
Set-Content job.json '{"paymentBatchId":1,"orderBatchId":2,"strategy":"EXACT"}' -Encoding ascii
curl.exe -u $auth -X POST localhost:8085/api/jobs -H "Content-Type: application/json" --data-binary "@job.json"
```

- 업로드 응답의 `batchId` 를 Job 요청에 넣습니다. 업로드할 때마다 번호가 늘어납니다.
- Job 응답: 새로 실행하면 **201**, 같은 요청(배치·전략이 같음)이 이미 성공했으면 기존 결과를 돌려주고 **200** 입니다. 다시 계산하려면 `"force":true` 를 넣습니다.
- 다른 옵션: `"strategy":"AMOUNT_ONLY"`(금액만 비교), `"mode":"CHUNKED"`(해시 청크 처리, 결과는 IN_MEMORY 와 같음)
- 결과 건수는 `data/10k/expected.properties` 와 같아야 합니다. 10k 기준: `MISSING_IN_A 200, MISSING_IN_B 200, DUPLICATE 100, VALUE_DIFF 300`

성능 측정용 표준 데이터셋(1만 / 10만 / 100만 건)은 명령어 하나로 만듭니다. 시드가 고정이라 언제 다시 만들어도 같은 데이터가 나오고, `data/` 는 Git 에 올리지 않습니다. 생성 옵션은 [docs/DATASETS.md](docs/DATASETS.md).
```bash
powershell -ExecutionPolicy Bypass -File scripts\gen-datasets.ps1   # Windows PowerShell
bash scripts/gen-datasets.sh                                        # macOS / Linux / Git Bash
```

### 5) AI 보조 기능 켜기 (선택)
기본은 꺼져 있고, 꺼져 있어도 다른 기능은 그대로 동작합니다. 로컬 Ollama 로 무료로 쓸 수 있습니다.
```bash
ollama pull qwen2.5:7b        # https://ollama.com 설치 후 (약 4.7GB)
```
`.env` 에 `AI_ENABLED=true`, `AI_PROVIDER=ollama` 를 넣고 앱을 다시 시작합니다. Claude API 사용, 보내는 데이터 범위는 [AI 보조 기능](docs/wiki-pages/wiki-11-ai.md) 을 보세요.

### 테스트
```bash
./gradlew test                 # 단위 + 통합 (H2 사용, Docker 불필요)
```
직접 실행해 확인하는 절차는 [수동 테스트 가이드](docs/manual-test/README.md) 에 있습니다.
커버리지: `build/reports/jacoco/test/html/index.html`

### 문제 해결

| 증상 | 원인과 해결 |
|---|---|
| 시작할 때 `Access denied for user 'recon'@'...'` → `Unable to determine Dialect` | `.env` 의 `DB_PASSWORD` 가 MySQL 볼륨을 처음 만들 때의 비밀번호와 다릅니다. MySQL 은 비밀번호를 **볼륨 생성 시 한 번만** 적용합니다. 예전 비밀번호로 되돌리거나, 데이터가 필요 없으면 `docker compose down -v` 후 `docker compose up -d` 로 볼륨을 다시 만듭니다 (**저장된 데이터가 모두 지워집니다**) |
| 시작할 때 `Schema validation: missing table` / `missing column` | DB 스키마가 엔티티와 다릅니다. 아주 예전 버전으로 만든 DB 라면 일부 테이블이 없는 상태로 baseline 된 것일 수 있습니다. 데이터가 필요 없으면 `docker compose down -v` 후 다시 올립니다 (**저장된 데이터가 모두 지워집니다**). 필요하면 백업 후 `V1__baseline.sql` 에서 빠진 부분만 직접 적용합니다 |
| 시작할 때 `Migration checksum mismatch` | 이미 적용한 `V*.sql` 파일이 수정되었습니다. 파일을 원래대로 되돌리고 변경은 새 버전 파일로 추가합니다 |
| `Communications link failure` | MySQL 컨테이너가 꺼져 있거나 아직 뜨는 중입니다. `docker ps` 로 `recon-mysql` 확인, 처음 만들 때는 10~20초 기다립니다. `.env` 의 `DB_PORT` 와 compose 포트가 같은지도 확인 |
| `Port 8085 was already in use` | 앱이 이미 실행 중입니다(IDE 에서 띄운 것 등). 기존 프로세스를 끄거나 `server.port` 를 바꿉니다 |
| ADMIN 로그인이 안 됨 | `.env` 의 `ADMIN_USERNAME`/`ADMIN_PASSWORD` 가 비어 있거나, 앱이 다른 작업 디렉터리에서 실행되어 `.env` 를 못 읽었습니다 |
| API 가 `401` | 인증 정보가 없거나 틀렸습니다. PowerShell 이면 `$auth` 를 읽는 줄을 같은 창에서 먼저 실행했는지 확인 |
| `Enter host password for user '-X'` | PowerShell 에서 `$auth` 가 비어 있어 `-u` 뒤의 `-X` 가 사용자 이름으로 읽힌 것입니다. `Ctrl+C` 후 `$auth` 를 다시 읽습니다 |
| curl 이 `Invoke-WebRequest` 오류를 냄 | PowerShell 의 `curl` 별칭입니다. `curl.exe` 로 실행합니다 |
| 한글이 깨짐 | PowerShell 에서 `chcp 65001` 후 실행하세요. Gradle / bootRun / 테스트 JVM 은 `gradle.properties`, `build.gradle` 에서 UTF-8 로 고정되어 있습니다 |

### 부분취소·환불 대조 (`NET`)
결제 CSV 에 `cancel_amount`, 주문 CSV 에 `refund_amount` 컬럼을 **선택으로** 붙일 수 있습니다(필수 컬럼 뒤, 없거나 비면 0). `strategy=NET` 은 `amount - cancel_amount` 와 `total_amount - refund_amount` 를 비교하고, 결제 상태 `partial_cancelled` 는 `PAID` 로 봅니다. `EXACT` 는 원 금액을 비교합니다.

### 원천 수집

`POST /api/ingest?type=PAYMENT|ORDER&from=2026-11-01&to=2026-11-01` 은 가져온 데이터를 CSV 업로드와 같은 검증·적재 경로로 넣는다. 응답의 `batchId` 를 Job 요청에 쓴다.

- 결제: PortOne V2 `GET /payments`. `.env` 의 `PORTONE_API_SECRET` 이 필요하다. **생성 시각** 기준으로 기간을 거르고, `merchant_uid` 에는 PortOne 결제 `id`, `payment_id` 에는 `transactionId` 를 넣는다. 고객 정보는 읽지 않는다
- 주문: `INGEST_DROP_FOLDER` 의 `orders_yyyyMMdd.csv`. 기간의 모든 날짜 파일이 있어야 한다. 같은 이름의 `.ctl`(`rows=`, `amount_sum=`)이 있으면 날짜별로 대조하고, `recon.ingest.require-control-file=true` 면 없는 파일을 거부한다
- 건수·합계가 원천과 다르면 배치를 만들지 않는다 (부분 적재 없음)
- 실제 PortOne 계정으로는 아직 호출해 확인하지 않았다

### 날짜 단위 정기 대조

`recon.schedule.enabled=true` 와 `recon.schedule.mode=DAILY_PERIOD` 를 함께 설정한다. 기본값 `LATEST_BATCH` 는 최근 배치 두 개를 대조하는 기존 방식이다.

- 매일 03:00(Asia/Seoul, `daily-cron`)에 어제를 수집해 기간 Job(`grace-minutes` 30)을 실행하고, 자동 해소가 이어진다
- 시작할 때 최근 7일(`catch-up-days`) 중 성공하지 않은 날짜를 채운다
- 보류 건이 있던 날짜는 다음 날 데이터까지 받아 한 번 더 대조한다. 이전 Job 은 `SUPERSEDED` 가 된다
- 여러 서버가 떠 있어도 `scheduled_run.run_date UNIQUE` 로 한 곳만 맡는다. 2시간 넘게 `RUNNING` 이면 중단된 것으로 본다
- 유예가 있으면 전날 데이터도 수집하므로 주문 폴더에 전날 파일이 있어야 한다

### 원천 데이터 보존 기간

`recon.retention.source-days` 를 1 이상으로 두면 매일 04:00 에 기간이 지난 배치의 `source_payment` / `source_order` 행만 지운다. 기본값 0 은 끔이다. **삭제는 되돌릴 수 없다.**

- 배치 정보, Job, 불일치, 처리 이력은 남는다. 정확히 N일 된 배치는 지우지 않는다
- `OPEN` 불일치(보류 포함)가 있거나 실행 중인 Job 이 쓰는 배치는 건너뛴다. `SUPERSEDED` Job 의 `OPEN` 은 처리할 수 없으므로 막지 않는다
- 정리된 배치로 Job 을 요청하면 409. 같은 파일을 다시 올리면 새 배치가 된다
- 결과는 로그, `retention_run` 테이블, `recon.retention.batches` / `recon.retention.rows` 지표로 확인한다

## 6. API

| Method | URL | 권한 | 설명 |
|---|---|---|---|
| POST | `/api/uploads` | ADMIN | CSV 업로드 (`type=PAYMENT\|ORDER`, `file`, 헤더가 다르면 `mapping` JSON). 새로 적재 201, 같은 파일·매핑이면 기존 배치 200(`reused`). `force=true` 면 중복도 적재 |
| POST | `/api/uploads/mapping-suggestion` | ADMIN | AI 컬럼 매핑 제안 (`type`, `file`). 적재하지 않음. 헤더가 표준이면 AI 를 부르지 않음 |
| GET | `/api/uploads` | USER | 업로드 이력 (`origin`, `periodFrom`, `periodTo`, `verified` 포함). 최신 것부터 `limit`(기본 200, 최대 1000)건 |
| POST | `/api/ingest?type&from&to` | ADMIN | 기간의 원천 데이터를 수집해 적재 (31일 이내). 새 배치 201, 같은 내용 200, 실패 502 `INGEST_FAILED` |
| GET | `/api/scheduled-runs?from&to` | USER | 날짜별 정기 대조 기록 (비우면 최근 30일) |
| POST | `/api/jobs` | ADMIN | 대조 실행 (`strategy`, `mode`, `force`, `periodFrom`, `periodTo`, `graceMinutes`) — 새로 실행 201, 재사용 200. 기간은 `yyyy-MM-dd` 양 끝 포함(둘 다 지정), 비우면 배치 전체. `graceMinutes`(0~1440, 기본 0)는 기간과 함께 지정하며, 기간 앞뒤로 그만큼 넓게 읽고 키의 가장 이른 시각이 기간 안인 키만 보고. 기간 끝에서 유예 안쪽의 짝 없는 건은 보류(`tentative`, 사유 `CUTOFF`) |
| GET | `/api/jobs`, `/api/jobs/{id}` | USER | Job 조회. 목록은 대체된(`SUPERSEDED`) Job 제외, `includeSuperseded=true` 로 포함 (`/api/mismatches`, `/api/dashboard/summary` 도 같음) |
| POST | `/api/jobs/{id}/carry-over` | ADMIN | 같은 범위(전략 + 기간)의 직전 성공 Job 과 비교해 해소·이어받기를 다시 실행 (몇 번 불러도 같음) |
| DELETE | `/api/jobs/{id}?confirm={id}` | ADMIN | Job 과 불일치·처리 이력 삭제 |
| GET | `/api/mismatches` | USER | 불일치 목록 (`jobId,type,status,keyword,from,to,tentative,page,size` — from/to 는 발견일 `yyyy-MM-dd`, `tentative` 는 `false`(기본, 확정 건만)·`true`(보류만)·`all`) |
| GET | `/api/mismatches/{id}`, `/{id}/history` | USER | 상세, 상태 변경 이력 |
| PATCH | `/api/mismatches/{id}/status` | ADMIN | 상태 변경 (`status`, `memo`, `reason`). `IGNORED` 는 `reason` 필수(`TIMING`, `TEST_ORDER`, `MANUAL_ADJUSTED`, `KNOWN_ISSUE`, `DUPLICATE_SOURCE`, `OTHER`), `OTHER` 는 `memo` 필수 |
| PATCH | `/api/mismatches/status` | ADMIN | 일괄 상태 변경 (전부 또는 전무). 사유 규칙은 단건과 같음 |
| GET | `/api/jobs/{id}/mismatches/export` | USER | 불일치 CSV (목록과 같은 필터, UTF-8 BOM) |
| GET | `/api/mismatch-history/export?from&to` | USER | 상태 변경 이력 CSV |
| GET | `/api/dashboard/summary` | USER | 통계 (확정 건 기준, 보류 건수는 `tentative` 로 따로 제공) |
| GET | `/actuator/prometheus` | ADMIN | 운영 지표 (`PROMETHEUS_ENABLED=true` 일 때만) |
| POST | `/api/mismatches/{id}/ai-analysis` | ADMIN | AI 원인 분석 (`refresh`). 결과가 있으면 재사용. 꺼져 있으면 503 |
| GET | `/api/mismatches/{id}/ai-analysis` | USER | 저장된 AI 분석 (없으면 204) |
| POST | `/api/jobs/{id}/ai-summary` | ADMIN | AI Job 요약 (`refresh`). 직전 성공 Job 과 비교. 성공한 Job 만 |
| GET | `/api/jobs/{id}/ai-summary` | USER | 저장된 AI Job 요약 (없으면 204) |
| GET | `/api/mismatches/ai-search?q=` | USER | 문장을 불일치 필터 값으로 변환 (검색은 하지 않음, 버린 조건은 `warnings`) |
| GET | `/api/jobs/{id}/mismatch-groups` | USER | OPEN 불일치의 규칙 그룹 + 저장된 AI 이름 |
| POST | `/api/jobs/{id}/mismatch-groups/ai-labels` | ADMIN | 그룹에 AI 이름 붙이기 (`refresh`) |
| GET | `/api/jobs/{id}/mismatch-groups/ids?key=` | USER | 그룹의 OPEN id (일괄 변경용, 최대 1000, `truncated`) |

API 를 `curl -u` 처럼 HTTP Basic 으로 부를 때는 CSRF 토큰이 필요 없다. 화면에서 로그인한 세션이나 브라우저(`Origin` 헤더가 있는 요청)에서 상태를 바꾸는 요청은 `X-CSRF-TOKEN` 이 필요하며 화면이 자동으로 붙인다.

### 불일치 연속 추적과 자동 해소

기간을 지정한 Job 이 성공하면 같은 범위(전략 + 기간)의 직전 성공 Job 과 자동으로 비교한다. 대체된 Job 은 후보에서 뺀다. 이어받기가 끝나면 직전 Job 은 `SUPERSEDED` 가 되어, 남은 불일치가 두 번 보이지 않는다.

- 직전 `OPEN` 인데 이번에 없는 키는 `RESOLVED` (`system:auto`, "Job #N 에서 해소")
- 직전 `IGNORED`/`RESOLVED` 이고 이번에도 같은 키·같은 유형이면 같은 상태와 사유를 이어받는다
- 응답의 `firstSeenJobId` 는 그 키가 처음 잡힌 Job 이다
- 비교에 실패해도 Job 결과는 그대로이고, `carry-over` API 로 다시 돌릴 수 있다. 기간 없는 Job 은 대상이 아니다

### 알림과 운영 지표

| 규칙 | 조건 (기본값) |
|------|------|
| `JOB_FAILED` | Job 실패 |
| `MISMATCH_SPIKE` | 보류를 뺀 OPEN 100건 이상, 또는 같은 전략의 직전 성공 Job 보다 50% 이상 증가(10건 이상일 때) |
| `AMOUNT_GAP` | `VALUE_DIFF` 금액 차이 절댓값 합계 100,000 이상 |

채널은 `NOTIFY_CHANNEL`(`log`, `slack`, `mail`)로 고르고 임계치는 `recon.notify.*` 로 바꾼다. 알림에는 건수·금액·Job 링크만 담는다. 같은 Job 의 같은 규칙은 한 번만 보내며, 전송에 실패해도 Job 결과는 그대로이고 다시 보내지 않는다. 서버가 실행 도중 종료돼 시작할 때 `FAILED` 로 정리한 Job 은 알리지 않는다.

지표: `recon.job.duration`, `recon.job.mismatches`, `recon.mismatch.open`, `recon.ingest.rows`.

## 7. 성능

> 측정 환경: Windows 11, CPU 20코어, RAM 16GB, JDK 21.0.12.1, MySQL 8.0.24, -Xmx1g (100만 측정만 -Xmx4g)
> 측정 방법: `./gradlew bootRun -Pxmx=1g --args="--spring.profiles.active=perf --perf.dataset=data/100k --perf.confirm=recon_perf --perf.label=..."`
> 3회 평균, 워밍업 1회 제외, 모든 실행에서 expected 와 100% 일치 확인

**핵심 개선 (Before → After)**

| 개선 | Before | After | 효과 |
|---|---|---|---|
| JDBC batch, 10만 건 합계 | 45.4초 | 11.4초 | 74.9% 단축 |
| JDBC batch, 100만 건 합계 (-Xmx4g) | 505.8초 | 112.2초 | 77.8% 단축 |
| 청크 처리, 100만 건에서 통과한 최소 힙 | 768MB (IN_MEMORY) | 384MB (CHUNKED 16) | 50% 감소, 대조 구간은 4.8초 → 18.4초 |


| 데이터 규모 | 방식 | 업로드 적재 | 대조 | 결과 저장 | 합계 | 비고 |
|---|---|---|---|---|---|---|
| 10만 | baseline (JPA saveAll) | 39.8초 | 3.5초 | 1.8초 | 45.4초 | 3회 평균 |
| 10만 | JDBC batch (size 500) | 8.2초 | 3.7초 | 0.3초 | 12.5초 | 3회 평균 |
| 10만 | JDBC batch (size 1000) | 7.6초 | 3.2초 | 0.3초 | 11.4초 | 3회 평균, 기본값 |
| 10만 | JDBC batch (size 5000) | 7.6초 | 3.6초 | 0.3초 | 11.7초 | 3회 평균 |
| 10만 | JDBC batch (rewrite off, size 1000) | 23.0초 | 3.5초 | 1.1초 | 27.8초 | 3회 평균, rewriteBatchedStatements=false |
| 100만 | baseline (JPA saveAll) | 442.7초 | 39.5초 | 20.3초 | 505.8초 | -Xmx4g 1회 측정, -Xmx1g 에서는 OOM |
| 100만 | JDBC batch (size 1000) | 70.5초 | 35.7초 | 3.2초 | 112.2초 | -Xmx4g 1회 측정 |
| 100만 | CHUNKED (16) | 146.1초 | 18.4초 | 5.8초 | 170.5초 | -Xmx384m 1회, MySQL 8.0.46 (위 행들과 DB 가 달라 시간 비교 불가) |

JDBC batch 로 업로드 적재는 10만 건에서 80.9%(39.8초 → 7.6초), 100만 건에서 84.1%(442.7초 → 70.5초) 줄었고 합계는 각각 74.9%, 77.8% 줄었습니다. batch size 는 1000 과 5000 이 같고 500 은 약 10% 느려 기본값 1000 을 유지했습니다. `rewriteBatchedStatements=false` 면 업로드가 약 3배 느려집니다.

상세 기록과 분석: [성능 측정 기록](docs/wiki-pages/wiki-7-performance.md). 위 표는 M6(#76~#87) 이전 코드로 측정했습니다. M6 이후에는 10만 건만 다시 측정했고(2026-12-14, Docker MySQL 8.0) 합계 11.6초(업로드 10.3, 대조 0.7, 저장 0.6)였습니다. DB 가 달라 위 값과 직접 비교하지 않습니다.

## 8. 설계 결정 (요약)

| 결정 | 이유 |
|---|---|
| 상태값을 원본 그대로 저장, 대조 시점에 매핑 | 매핑 규칙이 바뀌어도 재업로드가 필요 없다 |
| 키 하나당 불일치 1건 + 우선순위 | 같은 문제가 여러 건으로 부풀지 않게 |
| `MatchingStrategy` 로 비교 규칙 분리 | 엔진 수정 없이 규칙 추가 |
| 적재/저장은 JDBC batch | IDENTITY PK 에서 JPA `saveAll` 은 행마다 INSERT |
| 청크는 CRC32 해시 파티션 | 같은 키는 항상 같은 청크 → 경계에서 누락/중복이 없다 |
| 멱등성은 DB UNIQUE(`active_key`) 로 최종 방어 | 서버가 여러 대여도, 동시 요청이어도 안전 |
| CSV 파서 직접 구현 | 이 프로젝트에 필요한 범위가 작고 테스트로 검증 가능 |

## 9. 한계와 다음 단계

- 알려진 결함과 개선점은 [코드 리뷰 결과](docs/CODE-REVIEW.md) 를 봅니다.
- 실제 PortOne, Slack·메일, Claude API 호출은 확인하지 않았습니다. 로컬 Ollama 와 MySQL 은 [수동 테스트](docs/manual-test/README.md)에서 확인했습니다 (2026-12-14).
- 지원하지 않는 것: 퍼지(유사) 매칭, Excel 입력, 분할 결제. Job 은 동기 실행이고 업로드는 파일 전체를 메모리에 읽습니다.
- 다음 단계: 알림 후속 규칙(`RUN_MISSED`, `INGEST_FAILED`, `CARRY_OVER_FAILED`), Testcontainers 로 MySQL 전용 경로 검증, 업로드 스트리밍, 비동기 Job 과 진행률, 퍼지 매칭, Excel 입력

> 실무 운영에 필요한 기능은 **[실무 적용 로드맵(M6)](docs/design-production-roadmap.md)** 에 이슈 단위(P0~P11)로 정리했습니다. P0~P11 을 구현했습니다. 전체 이력은 [프로젝트 전체 기록](docs/PROJECT-RECORD.md)을 봅니다.

## 10. 회고

- **가장 어려웠던 문제:** 적재 병목(JDBC batch 로 해결), 100만 건 메모리(청크 처리), 다시 대조할 때의 이력 연결(직전 Job 과 이어 보기).
- **지킨 원칙:** 정답 데이터로 정확성을 먼저 고정하고 성능을 개선했습니다. 판정에는 AI 를 쓰지 않습니다.
- **아쉬운 점:** 수동 테스트를 늦게 했고, MySQL 전용 경로의 자동 테스트와 실제 외부 연동 확인이 없습니다.

전체 내용: [프로젝트 회고](docs/wiki-pages/wiki-10-retrospective.md)
