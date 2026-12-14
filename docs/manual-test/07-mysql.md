# 07. MySQL 전용 (#13 ~ #15, #76, #86 일부, #87)

[목차](README.md) · 이전: [06. 화면](06-web.md)

H2 에서는 할 수 없는 항목이다. 2026-12-14 에 Docker `recon-mysql` 로 DB-01~06 을 확인했다(아래 결과 기록).

> **반드시 별도 DB `recon_manual` 을 만들어 쓴다.** 평소 쓰는 `recon` 에서 하면 성능 측정이 데이터를 모두 지우고, 보존 기간 정리가 원천 행을 삭제한다.

---

## DB-01. 검증용 DB 만들기

**먼저 앱이 어느 MySQL 에 접속하는지 확인한다.** `.env` 의 `DB_PORT` 가 `3308` 이면 Docker 컨테이너 `recon-mysql` 이다. PC 에 따로 설치한 MySQL(보통 `3306`)은 **다른 서버**이므로, 거기서 만든 DB 는 앱에 보이지 않는다.

Docker 컨테이너라면 `root` 로 아래처럼 접속한다. 비밀번호는 `.env` 의 `DB_PASSWORD` 값이고, 앱 계정의 호스트는 `%` 다.

```powershell
docker exec -it recon-mysql mysql -u root -p
```

PC 에 설치한 MySQL 을 쓰는 경우(`DB_PORT` 가 그 서버의 포트일 때)에만:

```powershell
& "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe" -u root -p
```

`mysql>` 에서 먼저 앱 계정의 호스트를 확인한다.

```sql
SELECT user, host FROM mysql.user WHERE user = 'recon';
```

```sql
CREATE DATABASE recon_manual CHARACTER SET utf8mb4;
GRANT ALL PRIVILEGES ON recon_manual.* TO 'recon'@'localhost';
FLUSH PRIVILEGES;
```

조회 결과의 호스트가 `localhost` 가 아니면(`%` 등) 그 값으로 바꾼다. `recon` 계정이 없으면 `CREATE USER 'recon'@'localhost' IDENTIFIED BY '<.env 의 DB_PASSWORD 와 같은 값>';` 을 먼저 실행한다. `exit` 로 나온다.

Docker 컨테이너가 꺼져 있으면 `docker compose up -d` 로 먼저 켠다.

## DB-02. 빈 DB 에 마이그레이션 (#76)

이 장은 실제 DB 계정이 필요하다. 저장소 루트의 `.env` 에 `DB_USERNAME`, `DB_PASSWORD`, `DB_PORT` 를 채운다(`.env` 는 git 에 올라가지 않는다). **창 ①** 에서 0-4 를 실행한 뒤:

```powershell
$env:DB_NAME = 'recon_manual'
```

```powershell
.\gradlew.bat bootRun --args="--server.port=8099 --recon.ingest.drop-folder=data/manual/drop"
```

**기대**: 로그에 `Successfully applied 12 migrations` 와 `Started ReconApplication`. `Schema validation` 오류가 없어야 한다.

mysql 창:

```sql
SELECT version, description, success FROM recon_manual.flyway_schema_history ORDER BY installed_rank;
```

버전 1~12, `success = 1`. **앱을 다시 켜면** 추가 적용 없이 뜬다.

## DB-03. 청크 모드 = 메모리 모드 (#14)

창 ③ 에서 도우미를 불러온 뒤:

```powershell
$pid1 = (Send-Csv PAYMENT data\manual\10k\payments.csv).Json.batchId
$oid1 = (Send-Csv ORDER   data\manual\10k\orders.csv).Json.batchId
$mem = (New-ReconJob $pid1 $oid1 @{ mode = 'IN_MEMORY' }).Json
$chk = (New-ReconJob $pid1 $oid1 @{ mode = 'CHUNKED'; force = $true }).Json
Expect 'IN_MEMORY' (Get-Counts $mem) '200/200/100/300'
Expect 'CHUNKED' (Get-Counts $chk) (Get-Counts $mem)
```

이전 결과가 이미 있으면(`reused`) 두 요청에 `force = $true` 를 넣는다.

## DB-04. 재시작 후에도 남는지 (#16, #86)

1. 앱을 끄고 DB-02 명령으로 다시 켠다
2. `(Invoke-Recon -Path /api/jobs).Json | Format-Table id, status` — 이전 Job 이 남아 있다
3. [03 장 SCH-01](03-ingest-schedule.md) 을 `bootTestRun ... profiles.active=test` 대신 `bootRun` 과 같은 `recon.schedule.*` 옵션으로 실행하고, 두 번째 시작에서 `scheduled_run.attempts` 가 늘지 않는지 본다

```sql
SELECT run_date, status, job_id, attempts, last_error FROM recon_manual.scheduled_run ORDER BY run_date;
```

**실행 중 종료 복구**: 100만 건 대조 중 앱 창을 닫고 다시 켜면 로그에 `중단된 Job N건을 FAILED 로 정리했습니다`.

## DB-05. 원천 데이터 보존 기간 (#87) — 삭제됨

`OPEN` 불일치가 있는 Job 의 배치는 지워지지 않으므로, 먼저 **어느 Job 도 쓰지 않는 배치**를 하나 만든다.

```powershell
$f = New-TextFile 'unused.csv' @('order_no,total_amount,status,ordered_at', 'U-1,100,PAID,2026-11-01T10:00:00')
$unused = (Send-Csv ORDER $f).Json.batchId
"정리 대상 배치: $unused"
```

앱을 끄고, 배치 생성일을 과거로 바꾼다.

```sql
UPDATE recon_manual.upload_batch SET created_at = NOW() - INTERVAL 3 DAY;
SELECT COUNT(*) FROM recon_manual.source_payment;
```

```powershell
.\gradlew.bat bootRun --args="--server.port=8099 --recon.retention.source-days=1 --recon.retention.cron='0 * * * * *'"
```

1분 안에 로그 `[RETENTION] 배치 N개, 원천 M행 정리`.

| 확인 | 기대 |
|---|---|
| `OPEN` 불일치가 있는 Job 이 쓰는 배치 | **삭제되지 않음** (`purged_at` NULL) |
| 어느 Job 도 안 쓰는 배치 | 원천 행 삭제, `purged_at` 채워짐 |
| `upload_batch`, `reconciliation_job`, `mismatch` | 그대로 |
| 정리된 배치로 대조 요청 | `409` |
| 같은 파일 재업로드 | 새 배치 `201` |

```sql
SELECT id, type, purged_at FROM recon_manual.upload_batch;
SELECT * FROM recon_manual.retention_run;
```

정리 후 창 ③ 에서 확인:

```powershell
Expect '정리된 배치로 대조 거부' (New-ReconJob $pid1 $unused).Code 409
```

하루에 한 번만 실행한다. 다시 시험하려면 `DELETE FROM recon_manual.retention_run;`.

## DB-06. 성능 측정 (#10, #12, #13, #15) — 전체 데이터 삭제

```powershell
if ($env:DB_NAME -ne 'recon_manual') { Write-Host '중단: DB_NAME 이 recon_manual 이 아닙니다' -ForegroundColor Red }
```

위 줄이 아무것도 출력하지 않을 때만 진행한다.

```powershell
.\gradlew.bat generateSample -Psize=100000 -PoutDir=data/100k
```

```powershell
.\gradlew.bat bootRun -Pxmx=1g --args="--spring.profiles.active=perf --perf.dataset=data/100k --perf.confirm=recon_manual --perf.label=manual --perf.repeat=3 --perf.warmup=1"
```

**기대**: 모든 반복이 expected 와 100% 일치. 시간은 [성능 기록](../wiki-pages/wiki-7-performance.md)과 비교한다(PC 마다 다르다). 청크는 `--perf.mode=CHUNKED` 를 덧붙인다.

## DB-07. 정리

```powershell
Remove-Item Env:DB_NAME
```

검증 DB 가 더 필요 없으면 root 로 `DROP DATABASE recon_manual;` (**되돌릴 수 없다. 이름을 확인한다**).

---

## 결과 기록

| ID | 항목 | 결과 | 비고 |
|---|---|---|---|
| DB-01 | 검증 DB | PASS | 2026-12-14, Docker `recon-mysql`, DB `recon_manual` |
| DB-02 | 마이그레이션 V1~V12 | PASS | 12개 모두 `success = 1` |
| DB-03 | CHUNKED 동일 | PASS | `200/200/100/300` |
| DB-04 | 재시작 | PASS | Job 유지, `attempts` 1 유지, 100만 건 대조 중 강제 종료 후 `FAILED` 로 정리 |
| DB-05 | 보존 기간 | PASS | 배치 3개(7, 8, 9), 원천 2,010,001행 정리. `OPEN` 배치·Job·불일치 유지, 정리된 배치 대조 `409`, 재업로드 `201` |
| DB-06 | 성능 | PASS | 10만 건, IN_MEMORY, 측정 3회 평균 11.6초(업로드 10.3, 로드+비교 0.7, 저장 0.6), 모두 expected 와 일치. 청크 모드는 측정하지 않음 |
