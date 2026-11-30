# Recon 이슈 #14 ~ #23 실행 가이드 (코드 위주)

> **전제**
> - #14~#23의 기능 코드와 테스트는 **이미 main에 있습니다.** 그래서 이 문서의 코드는 ① 측정·검증 명령 ② 문서(README / Wiki / ADR) 변경 ③ 측정 결과에 따라 필요할 때만 쓰는 코드 변경입니다.
> - `__` 는 직접 측정해서 채울 값입니다. 측정하지 않은 값은 만들어 넣지 마세요.
> - 이 문서의 명령은 작성 환경에서 실행해 보지 못했습니다. 첫 실행에서 막히면 출력 전체를 알려 주세요.
> - 쉘은 Windows PowerShell 기준입니다.

| 이슈 | 브랜치 | 핵심 작업 |
|---|---|---|
| #14 청크 처리 | `perf/14-chunked-record` | 100만 건 IN_MEMORY vs CHUNKED 측정, 기록 |
| #15 인덱스 | `perf/15-index-record` | EXPLAIN 전/후, 쓰기 비용, ADR-008 |
| #16 멱등성 | `feature/16-idempotency-record` | 3회 요청 / 실패 재실행 / 동시 요청 검증 |
| #17 스케줄러 | `feature/17-scheduler-record` | cron 실행, on/off 플래그 검증 |
| #18 불일치 조회 | `feature/18-mismatch-search-record` | 필터/페이징, 대량 응답 시간 |
| #19 상태 관리 | `feature/19-status-record` | 상태 전이/이력 검증 |
| #20 대시보드 | `feature/20-dashboard-record` | 수치 일치, 통계 쿼리 EXPLAIN |
| #21 권한 | `feature/21-security-record` | 권한 정책 표, 401/403 검증 |
| #22 통합 테스트 | `test/22-integration-record` | 전체 테스트, README 테스트 방법 |
| #23 마무리 | `docs/23-final-record` | README 최종, 회고, Wiki |

---

## 0. 공통

### 0-1. 터미널 공통 변수 (새 탭을 열 때마다 먼저 실행)

```powershell
# 인코딩
chcp 65001 | Out-Null
[Console]::InputEncoding  = [System.Text.UTF8Encoding]::new($false)
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
$OutputEncoding = [Console]::OutputEncoding
$env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8"

# 경로 / .env 값
$root = "C:\jhg\work_banch\Data-reconciliation-and-inconsistency-detection-system"
Set-Location $root
$ds   = "C:/jhg/work_banch/Data-reconciliation-and-inconsistency-detection-system/data"
function EnvVal($k) { (Select-String -Path "$root\.env" -Pattern ("^" + [regex]::Escape($k) + "=(.*)$")).Matches[0].Groups[1].Value }

$u    = EnvVal "ADMIN_USERNAME"
$pw   = EnvVal "ADMIN_PASSWORD"
$auth = "${u}:${pw}"
$port = EnvVal "server.port"; if (-not $port) { $port = "8080" }
$base = "http://localhost:$port"
$db   = EnvVal "DB_NAME";     if (-not $db) { $db = "recon" }
$dbu  = EnvVal "DB_USERNAME"
$dbp  = EnvVal "DB_PASSWORD"

# MySQL 한 줄 실행 (ASCII SQL 만): Mysql "SELECT COUNT(*) FROM mismatch;"
function Mysql([string]$sql) { $sql | docker exec -i recon-mysql mysql "-u$dbu" "-p$dbp" $db --table 2>$null }

Test-Path "$ds/1m/expected.properties"     # True 여야 함
```

### 0-2. API 호출 헬퍼 (#16 ~ #21 에서 사용, 서버가 떠 있어야 함)

JSON 파일은 BOM 없는 UTF-8로 씁니다. PowerShell 5.1의 `>` / `Out-File`은 BOM이나 UTF-16 파일을 만듭니다.

```powershell
function Invoke-Upload($type, $file) {
  (curl.exe -s -u $auth -F "type=$type" -F "file=@$file" "$base/api/uploads") -join "" | ConvertFrom-Json
}

function Invoke-Job($pb, $ob, $strategy = "EXACT", $force = $false) {
  $f = Join-Path $env:TEMP "job.json"
  $json = @{ paymentBatchId = $pb; orderBatchId = $ob; strategy = $strategy; force = $force } | ConvertTo-Json -Compress
  [IO.File]::WriteAllText($f, $json, [Text.UTF8Encoding]::new($false))
  $o = @(curl.exe -s -u $auth -H "Content-Type: application/json" --data-binary "@$f" -w "`n%{http_code}" "$base/api/jobs")
  [pscustomobject]@{ Code = $o[-1]; Body = (($o[0..($o.Count - 2)] -join "") | ConvertFrom-Json) }
}

function Invoke-Patch($path, $obj) {
  $f = Join-Path $env:TEMP "patch.json"
  [IO.File]::WriteAllText($f, ($obj | ConvertTo-Json -Compress), [Text.UTF8Encoding]::new($false))
  $o = @(curl.exe -s -u $auth -X PATCH -H "Content-Type: application/json" --data-binary "@$f" -w "`n%{http_code}" "$base$path")
  [pscustomobject]@{ Code = $o[-1]; Body = ($o[0..($o.Count - 2)] -join "") }
}

function Invoke-Get($path) {
  (curl.exe -s -u $auth "$base$path") -join "" | ConvertFrom-Json
}
```

서버는 별도 탭에서 띄웁니다.

```powershell
# 서버 탭 (종료: Ctrl+C)
Set-Location C:\jhg\work_banch\Data-reconciliation-and-inconsistency-detection-system
docker compose up -d
.\gradlew.bat bootRun
```

### 0-3. 이슈 시작 템플릿 (이전 PR이 머지된 뒤 시작)

```powershell
git status -sb
git fetch origin --prune
git branch -r --contains <이전-브랜치>      # origin/main 이 보여야 머지 완료
git switch main
git pull origin main
git switch -c <새-브랜치>
```

### 0-4. 이슈 마무리 템플릿

```powershell
.\gradlew.bat test                          # BUILD SUCCESSFUL 확인
git status -sb
git add <바꾼 파일들>
git commit -m "<type>: <한글 요약> (#<이슈번호>)"
git log -3 --oneline                        # 한글이 정상으로 보이는지
git push -u origin <브랜치>
```

PR 제목은 커밋 메시지와 같게, 본문은 각 절의 PR 설명을 씁니다. PR이 머지되면 Wiki(GitHub)도 같은 내용으로 저장하고, 그다음 이슈 체크박스를 체크합니다.

---

## 1. 이슈 #14 청크 단위 처리

브랜치 `perf/14-chunked-record` (이미 만들었다면 건너뜀)

```powershell
git status -sb
git fetch origin --prune
git branch -r --contains perf/13-jdbc-batch-record
git switch main
git pull origin main
git switch -c perf/14-chunked-record
```

### 1-1. 측정 (#14 커밋 `2cb2ac7` 기준 worktree)

```powershell
git worktree list
git worktree add ..\recon-14 perf/14-chunked          # 이미 있으면 생략
Copy-Item .env ..\recon-14\.env
Set-Location ..\recon-14
git log --oneline -1                                   # 2cb2ac7 이어야 함
Test-Path "$ds/1m/expected.properties"                # True 여야 함
```

(A) IN_MEMORY. 이미 측정한 값이라 다시 돌리지 않아도 됩니다.

| -Xmx | 업로드 적재 | 대조(로드+비교) | 결과 저장 | 합계 | 결과 |
|---|---|---|---|---|---|
| 2g | 72.6초 | 7.2초 | 2.5초 | 82.5초 | expected 일치 |
| 1g | 74.3초 | 7.3초 | 2.5초 | 84.3초 | expected 일치 |
| 768m | 72.0초 | 7.7초 | 2.6초 | 82.4초 | expected 일치 |
| 512m | - | - | - | - | OutOfMemoryError (대조 단계, `ReconciliationEngine.group`) |

(B) CHUNKED(16)

```powershell
foreach ($x in "768m","512m","384m","256m") {
  Write-Host "=== CHUNKED(16) -Xmx$x ==="
  .\gradlew.bat bootRun "-Pxmx=$x" "--args=--spring.profiles.active=perf --perf.dataset=$ds/1m --perf.mode=CHUNKED --recon.chunk.partitions=16 --perf.label=CHUNKED16-$x --perf.repeat=1 --perf.warmup=0"
  if ($LASTEXITCODE -ne 0) { break }
}
```

(C) 청크 수 4 / 16 / 64 (`$x`는 (B)에서 통과한 가장 작은 값)

```powershell
$x = "512m"
foreach ($n in 4,16,64) {
  Write-Host "=== CHUNKED($n) -Xmx$x ==="
  .\gradlew.bat bootRun "-Pxmx=$x" "--args=--spring.profiles.active=perf --perf.dataset=$ds/1m --perf.mode=CHUNKED --recon.chunk.partitions=$n --perf.label=CHUNKED$n-$x --perf.repeat=1 --perf.warmup=0"
}
```

정리와 테스트

```powershell
Set-Location $root
git worktree remove ..\recon-14
.\gradlew.bat test --tests "*ChunkEquivalenceTest" --tests "*ChunkedModeGuardTests"
.\gradlew.bat test
```

OOM이 나면 스택트레이스에 `CsvParser` / `UploadService`가 보이는지, `RowLoader` / `ReconciliationEngine`이 보이는지로 어느 단계인지 기록하세요. 업로드(CSV 파싱)는 청크 대상이 아니라서 힙을 많이 줄이면 CHUNKED도 업로드 단계에서 OOM이 날 수 있습니다.

### 1-2. README 변경

§7 성능 표의 100만 행을 아래로 교체합니다 (`__`는 측정 후).

```markdown
| 100만 | baseline (JPA saveAll), -Xmx4g | 442.7초 | 39.5초 | 20.3초 | 505.8초 | 1회 측정, -Xmx1g 에서는 OOM |
| 100만 | JDBC batch (#13), -Xmx4g | 70.5초 | 35.7초 | 3.2초 | 112.2초 | 1회 측정 |
| 100만 | IN_MEMORY, -Xmx2g | 72.6초 | 7.2초 | 2.5초 | 82.5초 | 1회 측정, #14 커밋 기준 |
| 100만 | IN_MEMORY, -Xmx1g | 74.3초 | 7.3초 | 2.5초 | 84.3초 | 1회 측정 |
| 100만 | IN_MEMORY, -Xmx768m | 72.0초 | 7.7초 | 2.6초 | 82.4초 | 1회 측정 |
| 100만 | IN_MEMORY, -Xmx512m | - | - | - | - | OutOfMemoryError (대조 단계) |
| 100만 | CHUNKED (16), -Xmx768m | __초 | __초 | __초 | __초 | 1회 측정 |
| 100만 | CHUNKED (16), -Xmx512m | __초 | __초 | __초 | __초 | 1회 측정 |
| 100만 | CHUNKED (16), -Xmx__ (최소 통과) | __초 | __초 | __초 | __초 | 1회 측정 |
| 100만 | CHUNKED (4 / 64), -Xmx__ | __ / __초 | __ / __초 | __ / __초 | __ / __초 | 청크 수 비교 |
```

§9 "한계와 다음 단계"에 한 줄 추가

```markdown
- 업로드(CSV 파싱)는 청크 처리 대상이 아니라 파일 전체를 메모리에 올린다. 힙을 더 줄이려면 업로드도 스트리밍이 필요하다.
```

### 1-3. Wiki 7번 변경 (`docs/wiki-pages/wiki-7-performance.md`와 GitHub Wiki)

"단계별 측정" 표에 행 추가 (이슈 열은 `#14`)

```markdown
| 2026-11-27 | #14 | 100만 (1,004,977 / 1,005,023) | IN_MEMORY, -Xmx2g | 72.6초 | 7.2초 | 2.5초 | 82.5초 | 1회, expected 일치 |
| 2026-11-27 | #14 | 100만 | IN_MEMORY, -Xmx1g | 74.3초 | 7.3초 | 2.5초 | 84.3초 | 1회, expected 일치 |
| 2026-11-27 | #14 | 100만 | IN_MEMORY, -Xmx768m | 72.0초 | 7.7초 | 2.6초 | 82.4초 | 1회, expected 일치 |
| 2026-11-27 | #14 | 100만 | IN_MEMORY, -Xmx512m | - | - | - | - | OutOfMemoryError (ReconciliationEngine.group) |
| __ | #14 | 100만 | CHUNKED (16), -Xmx768m | __초 | __초 | __초 | __초 | 1회 |
| __ | #14 | 100만 | CHUNKED (16), -Xmx512m | __초 | __초 | __초 | __초 | 1회 |
| __ | #14 | 100만 | CHUNKED (4 / 16 / 64), -Xmx__ | __ | __ | __ | __ | 청크 수 비교 |
```

"개선 요약" 표

```markdown
| JDBC 로 3컬럼만 읽기 (대조 단계) | 35.7초 (#13, -Xmx4g) | 7.2초 (IN_MEMORY, -Xmx2g) | 79.8% (합계 112.2초 → 82.5초, 26.5%) |
| 청크 처리 (메모리) | IN_MEMORY 는 -Xmx512m 에서 OOM | CHUNKED(16) 은 -Xmx__ 까지 통과 | 필요 힙 __ 감소 |
```

"3컬럼 읽기" 행은 #13(JPA 로드, -Xmx4g)과 #14(IN_MEMORY, -Xmx2g)를 비교한 값입니다. 힙이 다르고 1회 측정이라는 단서를 메모 열에 적으세요.

"분석 메모" 아래에 추가

```markdown
### #14 이후 (청크 처리)
- 이 커밋의 IN_MEMORY 는 이미 `RowLoader`(JDBC 3컬럼 읽기)를 쓴다. 그래서 baseline(JPA 로드)에서 -Xmx1g 에 OOM 이던 100만 건이 -Xmx768m 에서도 끝난다. 실패 지점은 -Xmx512m 의 대조 단계(`ReconciliationEngine.group`)다.
- CHUNKED(16) 은 -Xmx__ 까지 정상 완료한다. 시간은 IN_MEMORY 대비 __초 → __초(__배)다. 청크마다 batch 범위를 다시 훑기 때문이다.
- 청크 수 4 / 16 / 64 비교: 시간 __ / __ / __초, 통과 여부 __. 
- 업로드(CSV 파싱)는 청크 대상이 아니다. 최소 힙의 하한은 업로드 단계가 정한다. (OOM 위치: __)
```

"가설과 검증" 표의 마지막 행 결과 칸에 채웁니다.

```markdown
| 청크를 늘리면 메모리는 줄고 시간은 늘어난다 | N = 4 / 16 / 64 비교 (100만, -Xmx__) | __ |
```

### 1-4. Wiki 8번 ADR-004 "결과" 줄 교체

```markdown
- **결과**: 메모리는 1/N. 대신 청크마다 batch 범위를 다시 훑는다. 100만 건에서 IN_MEMORY 는 -Xmx512m 에서 OOM, CHUNKED(16) 은 -Xmx__ 에서 정상 완료(시간 __초 → __초). 청크 수 4 / 16 / 64 의 시간은 __ / __ / __초.
```

### 1-5. 커밋, push

```powershell
git add README.md docs/wiki-pages/wiki-7-performance.md docs/wiki-pages/wiki-8-adr.md
git commit -m "docs: 청크 처리 측정 결과와 ADR-004 수치 기록 (#14)"
git push -u origin perf/14-chunked-record
```

### 1-6. PR

제목: `docs: 청크 처리 측정 및 기록 (#14)`

```markdown
## 설명
- 청크 처리 코드(#14, 2cb2ac7)는 이미 main 에 반영되어 있어, 100만 건에서 IN_MEMORY 와 CHUNKED 를 같은 커밋에서 비교하고 기록한다.
- IN_MEMORY: -Xmx2g / 1g / 768m 에서 정상 완료(합계 82.5 / 84.3 / 82.4초), -Xmx512m 에서 대조 단계 OOM.
- CHUNKED(16): -Xmx__ 까지 정상 완료, 합계 __초. 청크 수 4 / 16 / 64 비교는 __ / __ / __초.
- 모든 실행에서 expected 와 100% 일치. 경계 누락/중복은 `ChunkEquivalenceTest` 로 검증된다.
- 업로드(CSV 파싱)는 청크 대상이 아니라는 한계를 README §9 에 추가했다.

## 관련 이슈
Closes #14

## 테스트
- `.\gradlew.bat test` 통과 (`ChunkEquivalenceTest`, `ChunkedModeGuardTests` 포함)
- 100만 건 측정 12회 안팎, 모두 정확성 OK

## 리뷰어 체크
- [ ] 로컬에서 빌드/테스트 통과 확인
- [ ] README §7, Wiki 7번, ADR-004 수치 일치 확인
```

### 1-7. 이슈 #14 체크박스

| 항목 | 체크 시점 |
|---|---|
| 100만 건에서 baseline의 메모리 사용량/OOM 여부 확인 | 지금 가능 (#12 baseline OOM 기록 + IN_MEMORY 512m OOM) |
| 키 범위 또는 해시 파티션 기반 청크 분할 대조 구현 | 지금 가능 (이미 구현) |
| 청크 크기별 시간/메모리 측정 | (C)까지 측정하고 Wiki에 기록한 뒤 |
| 청크 경계에서 결과가 누락/중복되지 않는지 검증 | `ChunkEquivalenceTest` 통과 + CHUNKED 실행의 정확성 OK 확인 후 |
| 100만 건에서 제한된 힙으로도 정상 완료 | (B)에서 CHUNKED가 통과한 뒤 |
| 청크 방식 결과가 인메모리 방식 결과와 동일 (expected 일치) | CHUNKED 실행의 정확성 OK 확인 후 |

---

## 2. 이슈 #15 인덱스 설계 및 EXPLAIN 분석

```powershell
git branch -r --contains perf/14-chunked-record
git switch main
git pull origin main
git switch -c perf/15-index-record
```

### 2-1. 데이터 준비 (main 코드, 100k)

```powershell
.\gradlew.bat bootRun "-Pxmx=1g" "--args=--spring.profiles.active=perf --perf.dataset=$ds/100k --perf.label=index-before --perf.repeat=1 --perf.warmup=0"
```

마지막 실행 데이터가 DB에 남아 있어야 `scripts/sql/15-index-experiments.sql`이 동작합니다.

### 2-2. EXPLAIN 실행 (A: 적용 전, B/C: 실험 후)

```powershell
docker cp scripts\sql\15-index-experiments.sql recon-mysql:/tmp/15.sql
docker exec recon-mysql sh -c "mysql -u$dbu -p$dbp $db --table < /tmp/15.sql" 2>$null |
  Out-File -Encoding utf8 "$env:TEMP\explain-15.txt"
notepad "$env:TEMP\explain-15.txt"
```

이 SQL 파일은 `[B]`, `[C]`에서 인덱스를 추가한 채로 끝납니다. 결과의 `type / key / rows / Extra / 시간`을 Wiki에 옮깁니다. 같은 파일의 Q1~Q7이 #18, #20의 쿼리이기도 합니다.

### 2-3. 쓰기 비용 [D]: 인덱스가 있을 때와 없을 때

```powershell
# 1) 인덱스가 있는 상태 (위 SQL 실행 직후)
.\gradlew.bat bootRun "-Pxmx=1g" "--args=--spring.profiles.active=perf --perf.dataset=$ds/100k --perf.label=index-with"

# 2) 인덱스를 지우고 같은 조건으로 다시
@"
ALTER TABLE source_payment DROP INDEX idx_payment_cover;
ALTER TABLE source_order   DROP INDEX idx_order_cover;
ALTER TABLE mismatch       DROP INDEX idx_mismatch_created;
"@ | Mysql
.\gradlew.bat bootRun "-Pxmx=1g" "--args=--spring.profiles.active=perf --perf.dataset=$ds/100k --perf.label=index-without"
```

### 2-4. 결정에 따른 코드 변경 (읽기 이득 > 쓰기 손해일 때만)

커버링 인덱스를 채택하면 `SourcePayment.java` / `SourceOrder.java`에 인덱스를 추가합니다.

```java
// SourcePayment.java
@Table(name = "source_payment", indexes = {
        @Index(name = "idx_payment_batch_key", columnList = "batch_id, merchant_uid"),
        @Index(name = "idx_payment_cover", columnList = "batch_id, merchant_uid, amount, status")   // #15
})

// SourceOrder.java
@Table(name = "source_order", indexes = {
        @Index(name = "idx_order_batch_key", columnList = "batch_id, order_no"),
        @Index(name = "idx_order_cover", columnList = "batch_id, order_no, total_amount, status")   // #15
})
```

새 인덱스가 앞의 인덱스를 포함하므로, 채택하면 기존 `idx_*_batch_key`를 삭제하는 것도 비교해 보세요. `ddl-auto: update`는 인덱스를 지워 주지 않으므로 DB에서 직접 `DROP INDEX` 합니다.

일별 추이 쿼리를 범위 조건으로 바꿔 `created_at` 인덱스를 쓰게 하려면 `DashboardService.java`의 `daily` 부분을 아래로 바꿉니다. 의미가 "데이터가 있는 최근 14일"에서 "최근 14일(달력 기준)"로 바뀝니다.

```java
// 추가 import: java.sql.Timestamp, java.time.LocalDate
Timestamp since = Timestamp.valueOf(LocalDate.now().minusDays(DAYS - 1L).atStartOfDay());
String dailyWhere = (jobId == null) ? " WHERE created_at >= ?" : where + " AND created_at >= ?";
Object[] dailyArgs = (jobId == null) ? new Object[]{since} : new Object[]{jobId, since};

List<DailyCount> daily = new ArrayList<>();
jdbc.query("SELECT CAST(created_at AS DATE) AS d, COUNT(*) FROM mismatch" + dailyWhere
                + " GROUP BY CAST(created_at AS DATE) ORDER BY d DESC LIMIT " + DAYS,
        (RowCallbackHandler) rs -> daily.add(new DailyCount(rs.getDate(1).toLocalDate().toString(), rs.getLong(2))),
        dailyArgs);
```

채택한 인덱스를 코드에 넣었다면 `.\gradlew.bat test`로 `DashboardServiceTests`(`dailyTrend` 포함)를 확인하세요. 채택하지 않으면 코드는 바꾸지 않고 DB에서 실험 인덱스를 지웁니다(2-3의 DROP).

### 2-5. Wiki 7번 "EXPLAIN 기록" (`docs/15-INDEX-GUIDE.md` 양식)

````markdown
## EXPLAIN 기록 (#15)

실험 DB: recon, 데이터: 100k(원본 약 20만 행), MySQL 8.0.24

### 주요 쿼리와 인덱스
| 쿼리 | 사용처 | 기존 인덱스 |
|---|---|---|
| Q1 결제 로드 (`WHERE batch_id`) | IN_MEMORY 로드 | idx_payment_batch_key |
| Q2 청크 로드 (`batch_id` + `MOD(CRC32(key), 16)`) | CHUNKED 로드 | idx_payment_batch_key |
| Q3 불일치 목록 (`job_id, type`, 최신순) | #18 목록 | idx_mismatch_job_type |
| Q4 상태별 건수 (`job_id, status`) | #18/#19 | idx_mismatch_job_status |
| Q5 유형 집계, Q6 상태 집계, Q7 일별 추이 | #20 대시보드 | - |

### 쿼리 Q1: 결제 로드 (batch_id 조건)
| 구분 | type | key | rows | Extra | 시간 |
|---|---|---|---|---|---|
| 적용 전 | __ | __ | __ | __ | __ms |
| 커버링 인덱스 적용 후 | __ | idx_payment_cover | __ | Using index | __ms |

(Q2 ~ Q7 도 같은 표로 기록)

### 쓰기 비용 (100k, 3회 평균)
| 구분 | 업로드 적재 | 결과 저장 | 합계 |
|---|---|---|---|
| 인덱스 있음 | __초 | __초 | __초 |
| 인덱스 없음 | __초 | __초 | __초 |

### 인덱스별 존재 이유
| 인덱스 | 컬럼 순서 근거 | 쓰이는 쿼리 |
|---|---|---|
| idx_payment_batch_key (batch_id, merchant_uid) | 동등 조건(batch_id)을 앞에, 키 조회/정렬을 뒤에 | Q1, Q2 |
| idx_mismatch_job_type (job_id, type) | job 필터 후 유형 필터 | Q3, Q5 |
| idx_mismatch_job_status (job_id, status) | job 필터 후 상태 필터 | Q4 |
| __ (채택 시) | __ | __ |
````

### 2-6. Wiki 8번 ADR-008 추가 (목록 표에도 한 줄 추가)

```markdown
| ADR-008 | 커버링 인덱스는 읽기 이득이 쓰기 비용보다 클 때만 채택 | 채택 / 보류 |
```

```markdown
### ADR-008: 인덱스 채택 기준
- **관련 이슈**: #15
- **상황**: 로드 쿼리(`batch_id`)와 대시보드 집계를 더 빠르게 만들 수 있지만, 인덱스는 INSERT 를 느리게 한다.
- **선택지**: (1) 현재 인덱스 유지 (2) 커버링 인덱스 `(batch_id, key, amount, status)` 추가 (3) 일별 추이에 `created_at` 인덱스 추가
- **결정**: __ (측정 후)
- **이유**: Q1 로드 __ms → __ms(Extra: __), 업로드 적재 __초 → __초(쓰기 비용 __%). 읽기 이득이 쓰기 손해보다 __.
- **결과**: __
```

### 2-7. README §8 설계 결정 표에 행 추가 (채택한 경우)

```markdown
| 인덱스는 EXPLAIN 과 쓰기 비용을 측정한 뒤 채택 | 읽기 이득이 쓰기 손해보다 클 때만 (Wiki ADR-008) |
```

### 2-8. 커밋, push

```powershell
git add README.md docs/wiki-pages/wiki-7-performance.md docs/wiki-pages/wiki-8-adr.md
# 코드를 바꿨다면 함께: git add src/main/java/com/example/recon/source src/main/java/com/example/recon/dashboard
git commit -m "docs: 인덱스 EXPLAIN 전후와 쓰기 비용 기록, ADR-008 추가 (#15)"
git push -u origin perf/15-index-record
```

### 2-9. PR

제목: `docs: 인덱스 EXPLAIN 분석 기록 (#15)`

```markdown
## 설명
- 주요 쿼리 Q1~Q7 의 EXPLAIN 을 적용 전/후로 기록하고, 인덱스별 존재 이유를 Wiki 7번에 문서화했다.
- 커버링 인덱스: 로드 쿼리 __ms → __ms, 쓰기(업로드 적재) __초 → __초.
- 결정: __ (ADR-008)

## 관련 이슈
Closes #15

## 테스트
- `.\gradlew.bat test` 통과
- 인덱스 on/off 로 PerfRunner 100k 를 각 3회 측정

## 리뷰어 체크
- [ ] 로컬에서 빌드/테스트 통과 확인
- [ ] Wiki 7번 EXPLAIN 표와 ADR-008 일치 확인
```

### 2-10. 이슈 #15 체크박스

| 항목 | 체크 시점 |
|---|---|
| 주요 쿼리 목록 정리 | Wiki 7번 쿼리 표를 저장한 뒤 |
| 인덱스 적용 전 EXPLAIN 결과 기록 | [A] 결과를 Wiki에 적은 뒤 |
| 복합 인덱스 설계 및 적용 (컬럼 순서 근거 포함) | 채택 결과와 근거를 적은 뒤 (기존 복합 인덱스 근거도 포함 가능) |
| 적용 후 EXPLAIN 및 소요 시간 비교 | [B], [C] 결과를 적은 뒤 |
| 쓰기 성능에 미치는 영향도 함께 측정 | 2-3 결과를 적은 뒤 |
| 적용 전/후 EXPLAIN과 시간이 Wiki에 기록됨 | GitHub Wiki 저장 후 |
| 인덱스별 존재 이유가 문서화됨 | "인덱스별 존재 이유" 표를 저장한 뒤 |

---

## 3. 이슈 #16 멱등성

```powershell
git branch -r --contains perf/15-index-record
git switch main
git pull origin main
git switch -c feature/16-idempotency-record
```

### 3-1. 테스트 (서버 없이)

```powershell
.\gradlew.bat test --tests "*JobIdempotencyTests"
```

`JobIdempotencyTests`는 같은 요청 3회, force 재계산, 전략이 다르면 다른 Job, 실패 후 재실행, RUNNING 중 충돌(409), 동시 요청 2개, 서버 재시작 시 RUNNING 정리를 검증합니다.

### 3-2. API로 직접 확인 (서버 탭이 떠 있어야 함)

```powershell
$pb = (Invoke-Upload "PAYMENT" "$ds/10k/payments.csv").id
$ob = (Invoke-Upload "ORDER"   "$ds/10k/orders.csv").id

1..3 | ForEach-Object {
  $r = Invoke-Job $pb $ob "EXACT"
  "{0}회: HTTP {1}  job={2}  valueDiff={3}  reused={4}" -f $_, $r.Code, $r.Body.id, $r.Body.valueDiff, $r.Body.reused
}
# 기대: 201 → 200 → 200, 같은 job id, 같은 valueDiff, reused false/true/true

Mysql "SELECT job_id, COUNT(*) AS mismatches FROM mismatch GROUP BY job_id ORDER BY job_id DESC LIMIT 3;"

# force=true: 지우고 다시 계산하되 건수는 그대로
$f = Invoke-Job $pb $ob "EXACT" $true
"force: HTTP {0}  job={1}  valueDiff={2}" -f $f.Code, $f.Body.id, $f.Body.valueDiff
```

### 3-3. Wiki 8번 ADR-005 "결과" 줄에 검증 한 줄 추가

```markdown
- **검증**: 같은 요청을 3회 보내면 201 → 200 → 200 으로 같은 Job 을 돌려주고 mismatch 건수가 같다(10k: __건). 동시 요청 2개에서도 성공 Job 은 하나(`JobIdempotencyTests`).
```

### 3-4. Wiki 9번 트러블슈팅 (실제로 겪은 것이 있다면 기록)

```markdown
### TS-00N: <멱등성 구현 중 겪은 문제 한 줄>
- **날짜**: __
- **관련 이슈**: #16
- **분류**: 트랜잭션

**증상**
__

**원인 분석**
__

**해결**
active_key UNIQUE(ADR-005)

**검증**
`JobIdempotencyTests` 7개 통과

**배운 점 / 재발 방지**
- __
```

### 3-5. 커밋, push, PR

```powershell
git add docs/wiki-pages/wiki-8-adr.md docs/wiki-pages/wiki-9-troubleshooting.md
git commit -m "docs: 멱등성 검증 결과를 ADR-005 에 기록 (#16)"
git push -u origin feature/16-idempotency-record
```

`docs/wiki-pages`에 9번 파일이 없다면 `git add`에서 빼고 GitHub Wiki에만 작성하세요.

제목: `docs: 멱등성 검증 결과 기록 (#16)`

```markdown
## 설명
- 같은 요청 3회 → 201 / 200 / 200, 같은 Job, 불일치 건수 동일(__건)을 API 로 확인했다.
- `JobIdempotencyTests` 7개(재실행, force, 실패 후 재실행, RUNNING 충돌 409, 동시 요청, 재시작 정리)가 통과한다.
- ADR-005 에 검증 결과를 추가했다.

## 관련 이슈
Closes #16

## 테스트
- `.\gradlew.bat test` 통과

## 리뷰어 체크
- [ ] 로컬에서 빌드/테스트 통과 확인
```

### 3-6. 이슈 #16 체크박스

| 항목 | 체크 시점 |
|---|---|
| "동일 Job"의 정의 결정 | ADR-005 / 코드의 `job_key` 정의가 문서에 있으면 가능 |
| 동일 Job 재실행 시 기존 결과 처리 정책 결정 (교체 or 거부) | 가능 (기본은 재사용, `force=true`는 교체) |
| mismatch UNIQUE 제약 적용 | 가능 (`uq_mismatch_job_key (job_id, match_key)`) |
| 실패 후 재실행 시나리오 처리 | `failedJobCanBeRerun` 통과 후 |
| 동시 실행 방지 | `concurrentSameRequests`, `runningJobBlocksSameRequest` 통과 후 |
| ADR 작성 | ADR-005 저장 후 |
| 같은 요청을 3회 보내도 mismatch 건수가 동일 | 3-2 결과 확인 후 |
| 실패 후 재실행 테스트 통과 | 3-1 통과 후 |
| 동시 요청 시 한 건만 실행됨 (테스트로 검증) | 3-1 통과 후 |

이슈 항목은 "mismatch UNIQUE 제약 (job_id, match_key, type)"이라고 적혀 있지만 코드는 `(job_id, match_key)`입니다(키당 불일치 1건, ADR-003). 이슈 항목 옆에 "ADR-003에 따라 type 제외"라고 메모를 남기고 체크하세요.

---

## 4. 이슈 #17 @Scheduled 주기 대조

```powershell
git branch -r --contains feature/16-idempotency-record
git switch main
git pull origin main
git switch -c feature/17-scheduler-record
```

### 4-1. 테스트

```powershell
.\gradlew.bat test --tests "*ReconciliationSchedulerTests"
```

### 4-2. 실제로 주기 실행 확인

서버 탭을 중지하고, 업로드된 배치가 있는 상태에서 30초 주기로 켭니다. 환경변수는 `recon.schedule.*` 설정을 덮어씁니다.

```powershell
$env:RECON_SCHEDULE_ENABLED = "true"
$env:RECON_SCHEDULE_CRON    = "*/30 * * * * *"
.\gradlew.bat bootRun
# 30초마다 "[SCHEDULE] Job #... " 로그가 찍히는지 확인 (같은 배치면 기존 결과를 재사용)
# 종료(Ctrl+C) 후 반드시 지운다
Remove-Item Env:RECON_SCHEDULE_ENABLED, Env:RECON_SCHEDULE_CRON
```

플래그가 꺼진 기본 상태(환경변수 없음)에서는 `[SCHEDULE]` 로그가 나오지 않아야 합니다.

```powershell
.\gradlew.bat bootRun        # 1분 정도 두고 [SCHEDULE] 로그가 없는지 확인
```

### 4-3. README §5에 추가

````markdown
### 주기 대조 (선택)
`application.yml` 의 `recon.schedule` 로 켜고 끈다. 기본은 꺼져 있다.

```yaml
recon:
  schedule:
    enabled: true            # 기본 false
    cron: "0 0 2 * * *"      # 매일 02:00
    strategy: EXACT
```

켜면 가장 최근 결제/주문 배치로 대조한다. 같은 배치 조합이면 기존 결과를 재사용한다(#16).
````

### 4-4. Wiki 4번 아키텍처에 한 줄

```markdown
- 주기 대조: `ReconciliationScheduler`(`recon.schedule.enabled=true` 일 때만 등록)가 cron 마다 최신 결제/주문 배치로 Job 을 실행한다. 중복 실행은 #16 의 멱등성으로 막고, 실행/건너뜀/실패는 `[SCHEDULE]` 로그로 남긴다.
```

### 4-5. 커밋, push, PR

```powershell
git add README.md docs/wiki-pages
git commit -m "docs: 주기 대조 설정과 검증 방법 기록 (#17)"
git push -u origin feature/17-scheduler-record
```

제목: `docs: 주기 대조 검증 및 사용법 기록 (#17)`

```markdown
## 설명
- cron `*/30 * * * * *` 로 실행해 `[SCHEDULE]` Job 이 자동 생성/재사용되는 것을 확인했다.
- `recon.schedule.enabled=false`(기본)에서는 스케줄러가 등록되지 않음을 확인했다.
- README §5 에 설정 방법을 추가했다.

## 관련 이슈
Closes #17

## 테스트
- `.\gradlew.bat test` 통과 (`ReconciliationSchedulerTests` 3개)

## 리뷰어 체크
- [ ] 로컬에서 빌드/테스트 통과 확인
```

### 4-6. 이슈 #17 체크박스

| 항목 | 체크 시점 |
|---|---|
| 스케줄러 구현 (cron 설정은 application.yml로 분리) | 가능 (`recon.schedule.cron`) |
| 대상 기간 계산 (예: 전일 데이터) | 구현은 "가장 최근 결제/주문 배치" 기준입니다. 이슈 항목 옆에 "최신 배치 기준으로 구현"이라고 메모를 남기고 체크하거나, 기간 계산이 꼭 필요하면 체크하지 말고 별도 이슈로 분리하세요. |
| 스케줄 실행 이력/실패 로그 | 4-2에서 `[SCHEDULE]` 로그를 확인한 뒤 (실행 이력은 Job 테이블에도 남음) |
| 중복 실행 방지 (#16 재사용) | `runsLatestBatchesAndReuses` 통과 후 |
| 설정한 주기에 Job이 자동 생성/실행됨 | 4-2 확인 후 |
| 스케줄러를 끌 수 있는 설정 플래그가 있다 | 가능 (`recon.schedule.enabled`) |

---

## 5. 이슈 #18 불일치 조회/필터 API 및 화면

```powershell
git branch -r --contains feature/17-scheduler-record
git switch main
git pull origin main
git switch -c feature/18-mismatch-search-record
```

### 5-1. 테스트

```powershell
.\gradlew.bat test --tests "*MismatchQueryServiceTests"
```

### 5-2. 대량 결과에서 응답 시간 측정

1) 100만 건 대조 결과를 DB에 남깁니다(불일치 8만 건). 서버 탭은 끄세요.

```powershell
.\gradlew.bat bootRun "-Pxmx=1g" "--args=--spring.profiles.active=perf --perf.dataset=$ds/1m --perf.label=list-api --perf.repeat=1 --perf.warmup=0"
```

2) 서버를 켜고, 같은 배치에 AMOUNT_ONLY Job을 하나 더 만들어 총 불일치를 10만 건 이상으로 만듭니다.

```powershell
# (서버 탭에서 .\gradlew.bat bootRun 실행 후)
Mysql "SELECT id, type FROM upload_batch ORDER BY id DESC LIMIT 2;"      # 결제/주문 배치 id 확인
$pb = __; $ob = __                                                       # 위 결과로 채움
$j2 = Invoke-Job $pb $ob "AMOUNT_ONLY"
"{0} job={1}" -f $j2.Code, $j2.Body.id
Mysql "SELECT COUNT(*) AS total_mismatch FROM mismatch;"                 # 10만 건 이상인지 확인
```

총 건수가 10만 건 미만이면 그 값을 그대로 기록하세요.

3) 응답 시간 (각 URL 5회 평균, 첫 호출은 워밍업)

```powershell
$job = (Invoke-Get "/api/jobs")[0].id           # 최신 job id 로 바꿔도 됨
$urls = @(
  "$base/api/mismatches?page=0&size=20",
  "$base/api/mismatches?jobId=$job&type=VALUE_DIFF&page=0&size=20",
  "$base/api/mismatches?jobId=$job&status=OPEN&page=100&size=20",
  "$base/api/mismatches?keyword=O-00&page=0&size=20"
)
foreach ($url in $urls) {
  curl.exe -s -u $auth -o NUL $url                       # 워밍업
  $t = 1..5 | ForEach-Object { [double](curl.exe -s -u $auth -o NUL -w "%{time_total}" $url) }
  "{0,7:N3}s  | {1}" -f (($t | Measure-Object -Average).Average), $url
}
```

화면은 브라우저에서 `$base/mismatches`와 상세(`$base/mismatches/<id>`)를 열어 필터와 VALUE_DIFF 필드별 A/B 값이 보이는지 확인합니다.

### 5-3. Wiki 7번에 추가

```markdown
### 불일치 목록 응답 시간 (#18)
조건: 불일치 __건(Job 2개), 각 URL 5회 평균, 로컬

| 요청 | 평균 응답 |
|---|---|
| 필터 없음, page 0 | __초 |
| jobId + type=VALUE_DIFF, page 0 | __초 |
| jobId + status=OPEN, page 100 | __초 |
| keyword=O-00 (접두 검색), page 0 | __초 |
```

### 5-4. README §7 아래에 한 줄

```markdown
불일치 __건 규모에서 목록 API 응답은 __초 이내 (Wiki - 성능 측정 기록 참고).
```

### 5-5. 커밋, push, PR

```powershell
git add README.md docs/wiki-pages/wiki-7-performance.md
git commit -m "docs: 불일치 목록 API 응답 시간 측정 기록 (#18)"
git push -u origin feature/18-mismatch-search-record
```

제목: `docs: 불일치 조회 API 응답 시간 측정 (#18)`

```markdown
## 설명
- 불일치 __건 규모에서 필터/페이징 조합의 응답 시간을 측정해 Wiki 7번에 기록했다.
- 필터(유형/상태/Job/기간/키워드)와 페이징은 `MismatchQueryServiceTests` 9개로 검증된다.

## 관련 이슈
Closes #18

## 테스트
- `.\gradlew.bat test` 통과
- 화면(목록/상세)에서 필터 조합과 VALUE_DIFF 상세 확인

## 리뷰어 체크
- [ ] 로컬에서 빌드/테스트 통과 확인
```

### 5-6. 이슈 #18 체크박스

| 항목 | 체크 시점 |
|---|---|
| GET /api/mismatches 필터, 페이징 | 가능 (`filterByType`, `paging` 등 통과 후) |
| 상세 조회 (VALUE_DIFF의 필드별 A/B 값 표시) | 5-2 화면 확인 후 |
| Mustache + Bootstrap 목록/상세 화면 | 화면 확인 후 |
| 대량 결과에서도 느려지지 않는지 확인 (인덱스 활용) | 5-3 표를 Wiki에 적은 뒤 |
| 필터 조합으로 조회 가능, 페이징 동작 | 테스트 통과 후 |
| 10만 건 이상 결과에서 목록 응답이 합리적인 시간 이내 | 총 불일치 건수와 응답 시간을 기록한 뒤. 총 건수가 10만 건 미만이면 실제 건수를 적고 체크 여부는 직접 판단하세요. |

---

## 6. 이슈 #19 처리 상태 관리

```powershell
git branch -r --contains feature/18-mismatch-search-record
git switch main
git pull origin main
git switch -c feature/19-status-record
```

### 6-1. 테스트

```powershell
.\gradlew.bat test --tests "*MismatchStatusTest" --tests "*MismatchStatusServiceTests"
```

### 6-2. API로 확인 (서버 탭이 떠 있고 불일치가 있어야 함)

```powershell
$m  = (Invoke-Get "/api/mismatches?size=3").content
$id = $m[0].id

(Invoke-Patch "/api/mismatches/$id/status" @{ status = "RESOLVED"; memo = "원인 확인함" }).Code      # 200
(Invoke-Patch "/api/mismatches/$id/status" @{ status = "IGNORED";  memo = "직접 전이" }).Code        # 400 (RESOLVED -> IGNORED 불가)
(Invoke-Patch "/api/mismatches/$id/status" @{ status = "OPEN";     memo = "재오픈" }).Code          # 200
Invoke-Get "/api/mismatches/$id/history" | ConvertTo-Json -Depth 4                                  # 이력 2건

# 일괄 변경: 전부 또는 전무
$ids = @($m[1].id, $m[2].id)
(Invoke-Patch "/api/mismatches/status" @{ ids = $ids; status = "IGNORED"; memo = "테스트 데이터" }).Code   # 200
```

### 6-3. Wiki 5번에 상태 전이 표 추가 (README §2에도 한 줄)

```markdown
### mismatch 상태 전이 (#19)
| 현재 \ 변경 | OPEN | RESOLVED | IGNORED |
|---|---|---|---|
| OPEN | 불가 (같은 상태) | 가능 | 가능 |
| RESOLVED | 가능 (재오픈) | 불가 | 불가 |
| IGNORED | 가능 (재오픈) | 불가 | 불가 |

- 허용되지 않는 전이는 400 이고 이력이 남지 않는다.
- 변경하면 처리자(로그인 사용자), 처리 시각, 메모를 기록하고 `mismatch_status_history` 에 건마다 이력이 남는다. 재오픈하면 처리자/시각이 비워진다.
- 일괄 변경은 전부 또는 전무: 하나라도 규칙에 어긋나면 아무것도 바뀌지 않는다.
```

### 6-4. 커밋, push, PR

```powershell
git add README.md docs/wiki-pages
git commit -m "docs: 처리 상태 전이 규칙과 검증 결과 기록 (#19)"
git push -u origin feature/19-status-record
```

제목: `docs: 상태 전이 규칙 문서화 및 검증 (#19)`

```markdown
## 설명
- OPEN → RESOLVED / IGNORED, 재오픈은 OPEN 으로만 허용하는 전이 규칙을 Wiki 5번에 표로 정리했다.
- API 로 허용 전이(200), 금지 전이(400), 이력 2건, 일괄 변경(전부 또는 전무)을 확인했다.

## 관련 이슈
Closes #19

## 테스트
- `.\gradlew.bat test` 통과 (`MismatchStatusTest` 4개, `MismatchStatusServiceTests` 7개)

## 리뷰어 체크
- [ ] 로컬에서 빌드/테스트 통과 확인
```

### 6-5. 이슈 #19 체크박스

| 항목 | 체크 시점 |
|---|---|
| 상태 정의: OPEN → RESOLVED / IGNORED | 가능 |
| 허용되는 상태 전이 규칙 정의 (재오픈 여부) | 6-3 표 저장 후 |
| PATCH /api/mismatches/{id}/status | 6-2 확인 후 |
| 처리자, 처리 시각, 메모 기록 | `resolve` 테스트 통과 후 |
| 다건 일괄 상태 변경 (선택) | 가능 (`bulkSuccess`) |
| 허용되지 않은 전이는 400 응답 | 6-2의 400 확인 후 |
| 상태 변경 이력이 남는다 | 6-2 이력 조회 확인 후 |
| 상태 전이 단위 테스트 통과 | 6-1 통과 후 |

---

## 7. 이슈 #20 대시보드 (Chart.js)

```powershell
git branch -r --contains feature/19-status-record
git switch main
git pull origin main
git switch -c feature/20-dashboard-record
```

### 7-1. 테스트

```powershell
.\gradlew.bat test --tests "*DashboardServiceTests"
```

### 7-2. 대시보드 수치와 DB 직접 조회 비교 (서버 탭이 떠 있어야 함)

```powershell
$s = Invoke-Get "/api/dashboard/summary"
"API  total={0}" -f $s.total
$s.byType.PSObject.Properties   | ForEach-Object { "API  type   {0,-14} {1}" -f $_.Name, $_.Value }
$s.byStatus.PSObject.Properties | ForEach-Object { "API  status {0,-14} {1}" -f $_.Name, $_.Value }

Mysql "SELECT COUNT(*) AS total FROM mismatch;"
Mysql "SELECT type, COUNT(*) AS cnt FROM mismatch GROUP BY type;"
Mysql "SELECT status, COUNT(*) AS cnt FROM mismatch GROUP BY status;"
Mysql "SELECT CAST(created_at AS DATE) AS d, COUNT(*) AS cnt FROM mismatch GROUP BY d ORDER BY d DESC LIMIT 14;"

# Job 하나 기준 (job 별 집계)
$jobId = $s.recentJobs[0].id
(Invoke-Get "/api/dashboard/summary?jobId=$jobId").total
Mysql "SELECT COUNT(*) FROM mismatch WHERE job_id = $jobId;"
```

화면은 `$base/dashboard`에서 도넛(유형), 막대(상태), 라인(추이) 3종과 최근 Job 카드를 확인합니다.

### 7-3. 통계 쿼리 EXPLAIN

#15의 `15-index-experiments.sql`에서 Q5(유형), Q6(상태), Q7(일별 추이)의 결과를 가져옵니다. #15에서 `created_at` 인덱스를 채택했다면 그 결과를 Q7에 반영합니다.

### 7-4. Wiki 7번에 추가

```markdown
### 대시보드 통계 쿼리 EXPLAIN (#20)
| 쿼리 | type | key | rows | Extra | 비고 |
|---|---|---|---|---|---|
| Q5 유형 집계 (`job_id` 조건) | __ | idx_mismatch_job_type | __ | __ | |
| Q6 상태 집계 (전체) | __ | __ | __ | __ | 전체 스캔이어도 집계는 DB 에서 |
| Q7 일별 추이 | __ | __ | __ | __ | `CAST(created_at AS DATE)` 는 인덱스를 못 쓴다 → #15 의 범위 조건 / 인덱스로 개선 |

대시보드 수치(유형별/상태별/전체)는 DB 직접 조회 결과와 모두 일치한다. (불일치 __건 기준)
```

### 7-5. 커밋, push, PR

```powershell
git add docs/wiki-pages/wiki-7-performance.md
git commit -m "docs: 대시보드 수치 검증과 통계 쿼리 EXPLAIN 기록 (#20)"
git push -u origin feature/20-dashboard-record
```

제목: `docs: 대시보드 수치 검증 및 통계 쿼리 EXPLAIN 기록 (#20)`

```markdown
## 설명
- 대시보드 API(전체/유형별/상태별) 수치가 DB 직접 조회 결과와 일치함을 확인했다. (불일치 __건)
- 통계 쿼리 Q5~Q7 의 EXPLAIN 을 Wiki 7번에 기록했다.

## 관련 이슈
Closes #20

## 테스트
- `.\gradlew.bat test` 통과 (`DashboardServiceTests` 5개)
- `/dashboard` 화면에서 차트 3종과 최근 Job 카드 확인

## 리뷰어 체크
- [ ] 로컬에서 빌드/테스트 통과 확인
```

### 7-6. 이슈 #20 체크박스

| 항목 | 체크 시점 |
|---|---|
| 통계 API: 유형별 건수, 상태별 건수, 일별 추이 | 가능 (`/api/dashboard/summary`) |
| Chart.js 차트 3종 (유형 도넛, 상태 막대, 추이 라인) | 화면 확인 후 |
| 최근 Job 요약 카드 | 화면 확인 후 |
| 대시보드 수치가 DB 직접 조회 결과와 일치 | 7-2 결과가 모두 같은 뒤 |
| 통계 쿼리가 인덱스를 사용 (EXPLAIN 확인) | 7-4 표를 적은 뒤. Q7이 인덱스를 못 쓰면 체크하지 말고 #15의 개선안을 적용하거나 그 사실을 PR에 기록하고 직접 판단하세요. |

---

## 8. 이슈 #21 ADMIN 권한 적용

```powershell
git branch -r --contains feature/20-dashboard-record
git switch main
git pull origin main
git switch -c feature/21-security-record
```

### 8-1. 테스트

```powershell
.\gradlew.bat test --tests "*SecurityAccessTests" --tests "*UserServiceTests" --tests "*UserInputRulesTest"
```

### 8-2. 401 / 403 / 200 직접 확인 (서버 탭이 떠 있어야 함)

```powershell
curl.exe -s -o NUL -w "비로그인 API        : %{http_code}`n" "$base/api/mismatches"             # 401
curl.exe -s -o NUL -w "ADMIN 조회          : %{http_code}`n" -u $auth "$base/api/mismatches"    # 200
curl.exe -s -o NUL -w "비로그인 화면       : %{http_code}`n" "$base/dashboard"                  # 302 (로그인으로 이동)
curl.exe -s -o NUL -w "로그인 페이지       : %{http_code}`n" "$base/login"                      # 200
```

USER 계정은 `$base/signup`에서 만들고(회원가입은 USER) 아래로 확인합니다.

```powershell
$ua = "newuser:비밀번호"                                                                        # 방금 만든 계정으로 바꾸기
curl.exe -s -o NUL -w "USER 조회           : %{http_code}`n" -u $ua "$base/api/mismatches"      # 200
curl.exe -s -o NUL -w "USER 상태 변경      : %{http_code}`n" -u $ua -X PATCH -H "Content-Type: application/json" --data-binary "{}" "$base/api/mismatches/1/status"   # 403
```

### 8-3. README §6 / Wiki 3번에 권한 정책 표 (README에는 이미 권한 열이 있음)

```markdown
### 권한 정책 (#21)
| 기능 | 비로그인 | USER | ADMIN |
|---|---|---|---|
| 로그인, 회원가입, `/actuator/health` | 허용 | 허용 | 허용 |
| 조회 (GET `/api/**`, 화면) | 401 / 로그인으로 이동 | 허용 | 허용 |
| 업로드, Job 실행, 상태 변경 (그 외 `/api/**`) | 401 | 403 | 허용 |

- ADMIN 은 시작할 때 `.env` 의 `ADMIN_USERNAME` / `ADMIN_PASSWORD` 로 자동 생성된다.
- 회원가입으로 만든 계정은 USER 이다.
```

### 8-4. 커밋, push, PR

```powershell
git add README.md docs/wiki-pages
git commit -m "docs: 권한 정책 표와 401/403 검증 결과 기록 (#21)"
git push -u origin feature/21-security-record
```

제목: `docs: 권한 정책 표 및 접근 제어 검증 (#21)`

```markdown
## 설명
- 권한 정책 표(비로그인 / USER / ADMIN)를 정리하고 401 / 403 / 200 응답을 직접 확인했다.

## 관련 이슈
Closes #21

## 테스트
- `.\gradlew.bat test` 통과 (`SecurityAccessTests` 7개)

## 리뷰어 체크
- [ ] 로컬에서 빌드/테스트 통과 확인
```

### 8-5. 이슈 #21 체크박스

| 항목 | 체크 시점 |
|---|---|
| 로그인/회원가입 (Spring Security) | 가능 |
| ADMIN / USER 역할 정의 | 가능 |
| 권한 정책 표 작성 | 8-3 표 저장 후 |
| 미인증/권한 부족 시 응답 처리 (401 / 403) | 8-2 확인 후 |
| 권한 정책 표대로 접근이 제어됨 | 8-2 결과가 표와 같은 뒤 |
| 권한별 접근 테스트 통과 | 8-1 통과 후 |

---

## 9. 이슈 #22 통합 테스트

```powershell
git branch -r --contains feature/21-security-record
git switch main
git pull origin main
git switch -c test/22-integration-record
```

### 9-1. 전체 테스트와 결과 집계

```powershell
.\gradlew.bat clean test
$t = 0; $f = 0; $e = 0; $s = 0
Get-ChildItem build\test-results\test\*.xml | ForEach-Object {
  $x = [xml](Get-Content $_.FullName -Encoding UTF8)
  $t += [int]$x.testsuite.tests; $f += [int]$x.testsuite.failures
  $e += [int]$x.testsuite.errors; $s += [int]$x.testsuite.skipped
}
"tests=$t failures=$f errors=$e skipped=$s"
start build\reports\jacoco\test\html\index.html       # 커버리지
```

통합 시나리오만 따로

```powershell
.\gradlew.bat test --tests "*FullFlowIntegrationTests"
```

`FullFlowIntegrationTests`는 업로드 → 대조 → 목록 → 상태 변경 → 대시보드 전체 흐름(생성기 expected와 일치), 잘못된 헤더/타입 400, 전략 차이, 권한(401, USER 조회만, 없는 Job 404)을 검증합니다. 재실행 멱등성은 `JobIdempotencyTests`, 권한은 `SecurityAccessTests`가 담당합니다.

### 9-2. README §5 "테스트" 갱신

````markdown
### 테스트
```bash
./gradlew test                 # 단위 + 통합 (H2 사용, Docker 불필요)
```
- 전체 __개(단위 + 통합), 실패 0
- 통합 시나리오: 업로드 → 대조 → 목록 → 상태 변경 → 대시보드 (`FullFlowIntegrationTests`), 재실행 멱등성 (`JobIdempotencyTests`), 권한 (`SecurityAccessTests`)
- 커버리지: `build/reports/jacoco/test/html/index.html`
- MySQL 전용 경로(CHUNKED, `rewriteBatchedStatements`)는 H2 로 검증되지 않아 `perf` 프로파일 측정(Wiki 7번)으로 확인했다.
````

### 9-3. 커밋, push, PR

```powershell
git add README.md
git commit -m "docs: 테스트 실행 방법과 통합 테스트 범위 기록 (#22)"
git push -u origin test/22-integration-record
```

제목: `docs: 통합 테스트 범위와 실행 방법 기록 (#22)`

```markdown
## 설명
- `./gradlew test` 한 번으로 전체 __개 테스트가 통과한다. (실패 0)
- 통합 시나리오(전체 흐름, 멱등성, 권한)와 H2 로 검증되지 않는 MySQL 전용 경로를 README §5 에 기록했다.

## 관련 이슈
Closes #22

## 테스트
- `.\gradlew.bat clean test` 통과

## 리뷰어 체크
- [ ] 로컬에서 빌드/테스트 통과 확인
```

### 9-4. 이슈 #22 체크박스

| 항목 | 체크 시점 |
|---|---|
| Testcontainers(MySQL) 또는 테스트용 DB 구성 | 가능 (테스트용 DB로 H2 사용 → "또는" 조건 충족) |
| 시나리오 테스트: CSV 업로드 → Job 실행 → 유형별 건수 검증 | `fullFlow` 통과 후 |
| 재실행 멱등성 시나리오 | `JobIdempotencyTests` 통과 후 |
| 권한 시나리오 | `SecurityAccessTests`, `permissionsAndNotFound` 통과 후 |
| `./gradlew test` 한 번으로 전체 통과 | 9-1이 실패 0일 때 |
| 테스트 방법이 README에 기재됨 | 9-2 반영(머지) 후 |

---

## 10. 이슈 #23 README, 성능 결과 정리, 회고

```powershell
git branch -r --contains test/22-integration-record
git switch main
git pull origin main
git switch -c docs/23-final-record
```

### 10-1. 새 환경에서 README만 보고 실행되는지 확인

기존 컨테이너와 포트가 겹치므로 먼저 내립니다(볼륨은 유지됩니다).

```powershell
Set-Location $root
docker compose down

Set-Location $env:TEMP
git clone https://github.com/DevDash-boot/Data-reconciliation-and-inconsistency-detection-system.git recon-fresh
Set-Location recon-fresh
Copy-Item .env.example .env
notepad .env                              # DB 비밀번호, ADMIN_USERNAME / ADMIN_PASSWORD 설정
docker compose up -d
.\gradlew.bat bootRun                     # 이 탭은 서버 전용
```

다른 탭에서

```powershell
curl.exe -s http://localhost:8080/actuator/health
.\gradlew.bat generateSample -Psize=10000 -PoutDir=data/10k       # recon-fresh 폴더에서
# README §5 "샘플 데이터로 써보기" 의 curl 3줄이 그대로 동작하는지 확인
```

README의 `./gradlew`는 PowerShell에서 `.\gradlew.bat`입니다. 확인이 끝나면 정리합니다.

```powershell
Set-Location $env:TEMP\recon-fresh; docker compose down
Set-Location $root; docker compose up -d
Remove-Item -Recurse -Force $env:TEMP\recon-fresh
```

### 10-2. README 변경

§5 준비에 Windows 안내 추가

```markdown
> Windows PowerShell 에서는 `./gradlew` 대신 `.\gradlew.bat` 를 쓰고, 한글이 깨지면 `chcp 65001` 후 실행하세요. Gradle / bootRun / 테스트 JVM 의 인코딩은 `gradle.properties`, `build.gradle` 에서 UTF-8 로 고정되어 있습니다.
```

§7 성능 요약표 (Before / After). #13~#15 이후 값으로 채웁니다.

```markdown
| 구간 | 규모 | Before (baseline) | After | 개선 | 근거 |
|---|---|---|---|---|---|
| 업로드 적재 | 10만 | 39.8초 | 7.6초 | 80.9% (5.2배) | JDBC batch (#13) |
| 업로드 적재 | 100만 | 442.7초 | 70.5초 | 84.1% (6.3배) | JDBC batch (#13) |
| 결과 저장 | 100만 | 20.3초 | 3.2초 | 84.2% (6.3배) | JDBC batch (#13) |
| 대조(로드+비교) | 100만 | 35.7초 (#13, -Xmx4g) | 7.2초 (-Xmx2g) | 79.8% | JDBC 3컬럼 읽기 (#14 커밋) |
| 합계 | 100만 | 505.8초 (-Xmx4g) | 82.5초 (-Xmx2g) | 83.7% (6.1배) | #13 + #14 커밋, 1회 측정 |
| 메모리 | 100만 | -Xmx1g 에서 OOM (baseline) | CHUNKED(16) -Xmx__ 통과 | | 해시 파티션 (#14) |
| 인덱스 | 10만 | __ | __ | __ | EXPLAIN (#15) |
```

"합계 83.7%"는 baseline 합계(505.8초)와 #14 커밋 IN_MEMORY 합계(82.5초)의 비교입니다. 힙이 다르고 1회 측정이라는 단서를 비고에 남기세요. #15에서 인덱스를 채택해 코드가 바뀌었다면 최종 코드로 다시 측정한 값을 쓰세요.

§9 한계 확인 (#14, #15 내용 반영), §11 회고는 아래 Wiki 10번과 같은 내용으로 채웁니다.

### 10-3. 회고 (`docs/wiki-pages/wiki-10-retrospective.md` → README §11, Wiki 10번)

겪은 내용에 맞게 고쳐 쓰세요. 아래는 이 프로젝트에서 실제로 측정/확인된 사실로 채운 초안입니다.

```markdown
## 한 문단 요약
결제/주문 CSV 를 키 기준으로 대조해 불일치를 유형별로 분류하고, 처리 상태와 대시보드까지 관리하는 시스템을 만들었다. 100만 건 합계를 505.8초(baseline, -Xmx4g)에서 82.5초(-Xmx2g, JDBC batch + JDBC 읽기)로 줄였고, 해시 파티션 청크로 IN_MEMORY 가 OOM 이던 -Xmx512m 이하에서도 완료하게 했다(CHUNKED -Xmx__).

## 가장 어려웠던 문제 3가지
| # | 문제 | 원인 | 해결 | 배운 점 |
|---|---|---|---|---|
| 1 | 100만 건이 -Xmx1g 에서 OOM | 대조 전에 모든 행을 JPA 엔티티로 읽음 | JDBC 로 3컬럼만 읽기 → 해시 파티션 청크 | 측정 없이는 병목을 모른다. baseline 이 먼저다 (TS-002) |
| 2 | 업로드 100만 건에 442.7초 | IDENTITY PK 라서 saveAll 이 행마다 INSERT | JDBC batch + rewriteBatchedStatements (80.9% ~ 84.1% 단축) | 옵션 하나(rewrite off)로 3배 차이가 났다 (TS-003) |
| 3 | Windows 콘솔 한글 깨짐 | PowerShell 5.1(CP949) + Gradle 이 띄운 JVM 의 출력 인코딩 불일치 | chcp 65001 + `gradle.properties` / `build.gradle` UTF-8 고정 | 환경 문제도 원인을 층별로 나눠야 풀린다 (TS-001) |

## 선택과 이유 (가장 중요한 결정 3가지)
1. JPA 대신 JDBC batch — 업로드 적재 80.9% 단축 (ADR-002)
2. 해시 파티션 청크 — 같은 키는 항상 같은 청크라 경계 문제가 없다 (ADR-004)
3. 멱등성은 DB UNIQUE(`active_key`) — 동시 요청도 DB 가 최종 방어 (ADR-005)

## 계획 대비
| 항목 | 계획 | 실제 | 이유 |
|---|---|---|---|
| 기간 | 8주 | __주 | __ |
| 범위 | 23개 이슈 | __개 완료 | __ |

## 잘한 점
- baseline 을 먼저 측정하고 같은 조건으로 전/후를 비교했다.
- 측정하지 않은 가설은 "미검증"으로 남겼다.

## 아쉬운 점
- 업로드(CSV 파싱)는 청크 처리 대상이 아니라 힙 하한이 남는다.
- 테스트 DB 가 H2 라서 MySQL 전용 경로는 측정으로만 확인했다.
- 스케줄러 대상이 기간이 아니라 "최신 배치"다.

## 다음 단계 아이디어
- 퍼지 매칭, Excel 입력, 비동기 Job + 진행률
- Testcontainers 로 MySQL 전용 경로 검증
- 청크 쿼리 개선: 키 해시 컬럼 저장 후 범위 조회
- 업로드 스트리밍
```

### 10-4. Wiki 9번 트러블슈팅 (실제 겪은 3건)

```markdown
| TS-001 | Windows 콘솔 한글 깨짐 | 설정 | 2026-11-27 | #13 |
| TS-002 | 100만 건 baseline OOM | 성능 | 2026-11-27 | #12, #14 |
| TS-003 | rewriteBatchedStatements 를 끄면 batch 가 3배 느려짐 | 성능 | 2026-11-27 | #13 |
```

```markdown
### TS-001: Windows 콘솔 한글 깨짐
- **날짜**: 2026-11-27
- **관련 이슈**: #13
- **분류**: 설정

**증상**
`bootRun` 출력의 한글이 `占쏙옙占쏙옙`, `?꾨즺` 로 깨진다. PowerShell 로 만든 `job.json` 은 BOM 이 붙고 `sql.log` 는 UTF-16 이다.

**원인 분석**
- 터미널 코드페이지가 949(`chcp`), `[Console]::OutputEncoding` 이 `ks_c_5601-1987`.
- Gradle 이 띄운 JVM 은 터미널이 아니라 파이프로 출력해 `stdout.encoding` 이 MS949 로 잡힌다. Spring 로그(UTF-8)와 `System.out`(MS949)의 깨지는 모양이 서로 다르다.
- PowerShell 5.1 의 `>` / `Out-File` 은 UTF-16 / BOM 파일을 만든다.

**해결**
```powershell
chcp 65001
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
$env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8"
```
프로젝트에는 `gradle.properties`(`org.gradle.jvmargs`)와 `build.gradle`(JavaCompile / JavaExec / Test 의 UTF-8)을 추가했다.

**검증**
PR 후 `.\gradlew.bat bootRun` 출력의 한글이 정상으로 나오는지 확인한 결과: __

**배운 점 / 재발 방지**
- JSON 은 `[IO.File]::WriteAllText(path, text, [Text.UTF8Encoding]::new($false))` 로 쓴다.
```

````markdown
### TS-002: 100만 건 baseline OOM
- **날짜**: 2026-11-27
- **관련 이슈**: #12, #14
- **분류**: 성능

**증상**
baseline(JPA)에서 100만 건이 -Xmx1g 에 `OutOfMemoryError`(JPA 엔티티 조회 중). -Xmx4g 에서만 505.8초에 완료.

**원인 분석**
대조 전에 모든 행을 엔티티로 읽는다. #14 커밋의 IN_MEMORY 는 JDBC 로 3컬럼만 읽어 -Xmx768m 에서도 끝나지만, -Xmx512m 에서는 대조 단계(`ReconciliationEngine.group`)에서 OOM.

**해결**
해시 파티션 청크(`MOD(CRC32(key), N)`)로 나눠 대조 (ADR-004).

**검증**
CHUNKED(16) 은 -Xmx__ 에서 expected 와 일치하며 완료.

**배운 점 / 재발 방지**
- 업로드(CSV 파싱)는 청크 대상이 아니므로 힙 하한이 남는다.
````

```markdown
### TS-003: rewriteBatchedStatements 를 끄면 batch 가 3배 느려짐
- **날짜**: 2026-11-27
- **관련 이슈**: #13
- **분류**: 성능

**증상**
JDBC batch 인데도 10만 건 업로드가 23.0초(on 일 때 7.6초).

**원인 분석**
옵션이 꺼져 있으면 batch 를 여러 행짜리 INSERT 로 묶지 않고 행 단위로 보낸다. 그래도 JPA baseline(39.8초)보다는 42% 빠르다.

**해결**
JDBC URL 에 `rewriteBatchedStatements=true` (기본값).

**검증**
on 7.6초 / off 23.0초 (10만, 3회 평균, 정확성 OK)

**배운 점 / 재발 방지**
- 드라이버 옵션은 on/off 를 직접 비교한 뒤 문서에 남긴다.
```

### 10-5. Wiki Home "핵심 성과" 블록 (`docs/wiki-templates.md`의 Home 양식)

```markdown
## 핵심 성과
- 100만 건 대조 합계 505.8초 → 82.5초 (83.7% 단축, baseline 대비)
- 업로드 적재 80.9% ~ 84.1% 단축 (JDBC batch, 10만 / 100만)
- 100만 건을 -Xmx512m 이하에서도 완료 (CHUNKED, -Xmx__)
- 같은 요청 3회, 동시 요청에도 결과가 같다 (active_key UNIQUE)
- 테스트 __개 통과, 커버리지 __%
```

### 10-6. 커밋, push, PR

```powershell
git add README.md docs/wiki-pages
git commit -m "docs: README 최종화, 성능 Before/After 표와 회고 정리 (#23)"
git push -u origin docs/23-final-record
```

제목: `docs: README 최종화 및 회고 (#23)`

```markdown
## 설명
- 새 환경(클론 → .env → docker compose → bootRun)에서 README 의 실행 방법이 그대로 동작함을 확인했다.
- 성능 Before/After 표(근거: Wiki 7번 링크)와 Windows 실행 안내를 README 에 반영했다.
- 회고(가장 어려웠던 문제 3가지, 선택과 이유, 아쉬운 점, 다음 단계)와 트러블슈팅 TS-001~003 을 정리했다.

## 관련 이슈
Closes #23

## 테스트
- 새 폴더에 클론해 README 순서대로 실행, `/actuator/health` 와 샘플 업로드/대조 확인
- `.\gradlew.bat test` 통과

## 리뷰어 체크
- [ ] 로컬에서 빌드/테스트 통과 확인
- [ ] README 성능 수치와 Wiki 7번 수치 일치 확인
```

### 10-7. 이슈 #23 체크박스

| 항목 | 체크 시점 |
|---|---|
| README 최종화 (실행 방법이 실제로 동작하는지 새 환경에서 확인) | 10-1 확인 후 |
| 성능 결과 요약표 README에 반영 (Before/After) | 10-2 반영 후 |
| 아키텍처/ERD 최종본 반영 | README §4 와 Wiki 4, 5번이 현재 코드(스케줄러, 상태 이력, 사용자 테이블 포함)와 맞는지 확인 후 |
| 회고 작성 | 10-3 반영 후 |
| 다음 단계 아이디어 정리 | 10-3 반영 후 |
| 클론 후 README만 보고 실행 가능 | 10-1 확인 후 |
| 성능 수치와 근거(Wiki 링크)가 README에 있다 | README §7 에 Wiki 링크가 있을 때 |

---

## 11. 전체 마무리

```powershell
git switch main
git pull origin main
git worktree prune
git branch --merged main
# 로컬 정리 (각 PR 이 머지된 -record 브랜치만)
git branch -d perf/14-chunked-record perf/15-index-record feature/16-idempotency-record feature/17-scheduler-record feature/18-mismatch-search-record feature/19-status-record feature/20-dashboard-record feature/21-security-record test/22-integration-record docs/23-final-record
.\gradlew.bat clean test
```

| 이슈 | 모두 체크 가능한 조건 |
|---|---|
| #14 | (B) CHUNKED 통과 + (C) 청크 수 비교 + Wiki 저장 |
| #15 | EXPLAIN 전/후 + 쓰기 비용 + 인덱스 존재 이유 Wiki 저장 |
| #16 ~ #17 | 테스트 통과 + 4-2/3-2 확인 (#16의 UNIQUE 컬럼 차이와 #17의 "대상 기간"은 메모 후 체크) |
| #18 ~ #21 | 테스트 통과 + 각 절의 확인 결과 기록 (#18의 10만 건, #20의 Q7 EXPLAIN은 실제 값에 따라 판단) |
| #22 | `./gradlew test` 실패 0 + README 반영 |
| #23 | 새 환경 실행 확인 + README / 회고 / Wiki 저장 |

PR은 이슈 순서대로 머지하고, 각 PR의 Wiki 변경은 GitHub Wiki에도 같은 내용으로 저장한 뒤 이슈 체크박스를 체크하세요. PR 본문의 `Closes #N`은 머지하면 이슈를 자동으로 닫으니, 체크박스는 머지 전에 체크해 두세요.
