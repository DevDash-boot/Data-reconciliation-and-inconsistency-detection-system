# 01. 기본 흐름 (#1 ~ #21)

[목차](README.md) · 이전: [00. 준비](00-setup.md) · 다음: [02. 대조 옵션](02-reconcile-options.md)

권한 → 업로드 → 대조 → 조회 → 상태 처리 → 통계 순서다. **앱을 새로 켠 상태**에서 위에서부터 차례로 실행한다. 뒤 블록이 앞 블록의 변수를 쓴다.

---

## BASIC-01. 권한 (#21)

**목적**: 로그인 없이는 아무것도 못 하고, 일반 사용자(USER)는 조회만 된다.

```powershell
Expect '비로그인 API' (Invoke-Recon -Path /api/jobs -Anonymous).Code 401
Expect '비로그인 화면은 로그인으로 이동' (Invoke-Recon -Path /dashboard -Anonymous).Code 302
Expect '비로그인 health 는 허용' (Invoke-Recon -Path /actuator/health -Anonymous).Code 200
Expect '틀린 비밀번호' (Invoke-Recon -Path /api/jobs -User "$($env:ADMIN_USERNAME):wrong-password").Code 401
```

**USER 계정 만들기** (브라우저)

1. `http://localhost:8099/signup` 접속
2. 아이디 `viewer1`, 비밀번호 `admin1234`(로컬 시험용 임시 값) 입력 → **가입**
3. `가입되었습니다. 로그인해 주세요` 가 보이면 성공

**USER 권한 확인**

```powershell
$userPw = 'admin1234'
Expect 'USER 조회' (Invoke-Recon -Path /api/jobs -User "viewer1:$userPw").Code 200
Expect 'USER 대조 실행 거부' (Invoke-Recon -Method POST -Path /api/jobs -Body @{ paymentBatchId = 1; orderBatchId = 2 } -User "viewer1:$userPw").Code 403
Expect 'USER 업로드 화면 거부' (Invoke-Recon -Path /upload -User "viewer1:$userPw").Code 403
```

**실패하면**: `USER 조회` 가 401 이면 가입 때와 다른 비밀번호를 입력한 것이다.

---

## BASIC-02. CSV 업로드 (#3, #5, #12)

**목적**: 정상 파일이 전부 적재되고, 건수가 응답에 나온다.

```powershell
$p = Send-Csv PAYMENT data\manual\10k\payments.csv
$o = Send-Csv ORDER   data\manual\10k\orders.csv
$pid1 = $p.Json.batchId; $oid1 = $o.Json.batchId
Expect '결제 상태 코드' $p.Code 201
Expect '결제 적재 행' $p.Json.validRows 10043
Expect '주문 적재 행' $o.Json.validRows 10057
Expect '결제 오류 행' $p.Json.errorRows 0
"batchId: 결제=$pid1 주문=$oid1"
```

`201` 이 아니라 `200` 이면 이미 올린 파일이다(`reused`). 앱을 새로 켜지 않은 것이므로 건수만 확인한다.

---

## BASIC-03. 잘못된 행과 잘못된 파일 (#5)

**목적**: 일부 행이 틀려도 나머지는 적재하고, 헤더가 틀리면 파일 전체를 거부한다.

```powershell
$bad = New-TextFile 'bad-rows.csv' @(
  'order_no,total_amount,status,ordered_at',
  'X-1,100,PAID,2026-11-01T10:00:00',
  'X-2,abc,PAID,2026-11-01T10:00:00',
  'X-3,100,PAID,2026-13-01T10:00:00',
  ',100,PAID,2026-11-01T10:00:00')
$r = Send-Csv ORDER $bad
Expect '적재 행' $r.Json.validRows 1
Expect '오류 행' $r.Json.errorRows 3
$r.Json.errors | Format-Table -AutoSize
```

**기대 결과**: 오류 표에 3, 4, 5번째 줄과 각각의 이유(금액 형식, 날짜 형식, 키 비어 있음)가 나온다.

```powershell
$hdr = New-TextFile 'bad-header.csv' @('a,b', '1,2')
$r = Send-Csv ORDER $hdr
Expect '헤더 오류' $r.Code 400
$r.Json.message
```

**긴 값 확인** — 키가 100자(상태는 20자)를 넘는 행은 그 행만 오류가 되고, 나머지 행은 적재된다. ([리뷰 결과 R-01](../CODE-REVIEW.md))

```powershell
$long = New-TextFile 'long-key.csv' @(
  'order_no,total_amount,status,ordered_at',
  "$('K' * 300),100,PAID,2026-11-01T10:00:00",
  'X-9,100,PAID,2026-11-01T10:00:00')
$r = Send-Csv ORDER $long
Expect '긴 키 응답' $r.Code 201
Expect '오류 행' $r.Json.errorRows 1
Expect '적재 행' $r.Json.validRows 1
```

같은 명령을 다시 실행하면 파일 내용이 같아 `200`(기존 배치 재사용)이 나온다.

---

## BASIC-04. 대조 실행과 정답 비교 (#8, #9, #11)

**목적**: 결과가 정답(`expected.properties`)과 **정확히** 같다.

```powershell
$j = New-ReconJob $pid1 $oid1 @{ strategy = 'EXACT' }
$job1 = $j.Json.id
Expect '상태 코드' $j.Code 201
Expect '상태' $j.Json.status 'SUCCESS'
Expect '누락A/누락B/중복/값차이' (Get-Counts $j.Json) '200/200/100/300'
$j.Json.timingsMs
```

**기대 결과**: `loadMs`, `compareMs`, `saveMs` 시간이 함께 나온다.

**유형의 뜻**: 누락A = 주문은 있는데 결제가 없음, 누락B = 결제는 됐는데 주문이 없음.

---

## BASIC-05. 매칭 전략 (#7)

```powershell
$r = New-ReconJob $pid1 $oid1 @{ strategy = 'AMOUNT_ONLY' }
Expect 'AMOUNT_ONLY' (Get-Counts $r.Json) '200/200/100/149'
Expect '없는 전략 거부' (New-ReconJob $pid1 $oid1 @{ strategy = 'NOPE' }).Code 400
Expect '배치 유형을 바꿔 넣으면 거부' (New-ReconJob $oid1 $pid1).Code 400
Expect '없는 배치' (New-ReconJob 999999 $oid1).Code 404
```

`AMOUNT_ONLY` 는 상태 차이를 무시하므로 값차이만 줄어든다.

---

## BASIC-06. 멱등성 (#16)

**목적**: 같은 요청은 다시 계산하지 않는다.

```powershell
$r = New-ReconJob $pid1 $oid1 @{ strategy = 'EXACT' }
Expect '같은 요청은 200' $r.Code 200
Expect '같은 Job 번호' $r.Json.id $job1
Expect '재사용 표시' $r.Json.reused True
```

---

## BASIC-07. 불일치 조회·필터·페이지 (#18)

```powershell
function Total($query) { (Invoke-Recon -Path "/api/mismatches?jobId=$job1$query").Json.totalElements }
Expect '전체' (Total '') 800
Expect '값 차이만' (Total '&type=VALUE_DIFF') 300
Expect '중복만' (Total '&type=DUPLICATE') 100
Expect 'OPEN 만' (Total '&status=OPEN') 800
$page = (Invoke-Recon -Path "/api/mismatches?jobId=$job1&size=5&page=1").Json
Expect '페이지 크기' $page.content.Count 5
$key = $page.content[0].matchKey
Expect '키 검색' (Total "&keyword=$key") 1
Expect '잘못된 유형' (Invoke-Recon -Path '/api/mismatches?type=NOPE').Code 400
Expect '너무 큰 size' (Invoke-Recon -Path '/api/mismatches?size=201').Code 400
Expect '없는 ID' (Invoke-Recon -Path /api/mismatches/999999).Code 404
```

상세 1건 보기:

```powershell
(Invoke-Recon -Path "/api/mismatches?jobId=$job1&type=VALUE_DIFF&size=1").Json.content[0] | Format-List
```

`diffDetail` 에 `{"amount":{"a":"…","b":"…"}}` 처럼 결제(a)·주문(b) 값이 있다.

---

## BASIC-08. 상태 변경 (#19, #81)

**전이 규칙**: `OPEN → RESOLVED`, `OPEN → IGNORED`, `RESOLVED/IGNORED → OPEN` 만 된다.

```powershell
$ids = (Invoke-Recon -Path "/api/mismatches?jobId=$job1&status=OPEN&size=3").Json.content.id
$a, $b, $c = $ids
function Patch($id, $body) { Invoke-Recon -Method PATCH -Path "/api/mismatches/$id/status" -Body $body }

Expect '해결' (Patch $a @{ status = 'RESOLVED'; memo = '수동 확인' }).Code 200
Expect 'RESOLVED→IGNORED 거부' (Patch $a @{ status = 'IGNORED'; reason = 'TIMING' }).Code 400
Expect '사유 없는 무시' (Patch $b @{ status = 'IGNORED' }).Code 400
Expect 'OTHER 는 메모 필수' (Patch $b @{ status = 'IGNORED'; reason = 'OTHER' }).Code 400
Expect '사유 있는 무시' (Patch $b @{ status = 'IGNORED'; reason = 'TEST_ORDER' }).Code 200
Expect '다시 열기' (Patch $b @{ status = 'OPEN' }).Code 200
```

**일괄 변경은 전부 또는 전무** — `$a` 는 이미 RESOLVED 이므로 함께 보내면 `$c` 도 바뀌면 안 된다.

```powershell
Expect '일괄 거부' (Invoke-Recon -Method PATCH -Path /api/mismatches/status -Body @{ ids = @($c, $a); status = 'RESOLVED' }).Code 400
Expect '$c 는 그대로' (Invoke-Recon -Path "/api/mismatches/$c").Json.status 'OPEN'
Expect '일괄 성공' (Invoke-Recon -Method PATCH -Path /api/mismatches/status -Body @{ ids = @($b, $c); status = 'RESOLVED' }).Code 200
```

**이력**

```powershell
(Invoke-Recon -Path "/api/mismatches/$b/history").Json | Format-Table fromStatus, toStatus, changedBy, reason, changedAt
```

`$b` 는 `OPEN→IGNORED`, `IGNORED→OPEN`, `OPEN→RESOLVED` 3줄이 남는다. 처리자는 로그인 아이디다.

---

## BASIC-09. 대시보드 (#20)

```powershell
$s = (Invoke-Recon -Path "/api/dashboard/summary?jobId=$job1").Json
Expect '전체' $s.total 800
Expect '해결' $s.byStatus.RESOLVED 3
Expect '남은 OPEN' $s.byStatus.OPEN 797
$s.byType
```

화면 항목은 [06 장](06-web.md)에서 확인한다.

---

## BASIC-10. 업로드 이력 (#3)

```powershell
(Invoke-Recon -Path /api/uploads).Json | Select-Object -First 5 | Format-Table id, type, fileName, totalRows, validRows, errorRows
```

방금 올린 파일들이 최신 순으로 보인다.

---

## 결과 기록

| ID | 항목 | 결과 | 비고 |
|---|---|---|---|
| BASIC-01 | 권한 | PASS | 2026-12-14, H2 |
| BASIC-02 | 업로드 | PASS | 10043 / 10057 행 |
| BASIC-03 | 오류 행·헤더 | PASS | 긴 키는 해당 행만 오류 |
| BASIC-04 | 정답 비교 | PASS | `200/200/100/300` |
| BASIC-05 | 전략 | PASS | AMOUNT_ONLY `200/200/100/149` |
| BASIC-06 | 멱등성 | PASS |  |
| BASIC-07 | 조회·필터 | PASS |  |
| BASIC-08 | 상태 변경 | PASS | 일괄 변경은 전부 또는 전무 |
| BASIC-09 | 대시보드 | PASS | 해결 3, OPEN 797 |
| BASIC-10 | 업로드 이력 | PASS |  |
