# 02. 대조 옵션 (#77 ~ #81, #83, #84)

[목차](README.md) · 이전: [01. 기본 흐름](01-basic-flow.md) · 다음: [03. 수집과 정기 대조](03-ingest-schedule.md)

**앱을 새로 켠 상태**를 권장한다. 먼저 10k 배치를 준비한다.

```powershell
$pid1 = (Send-Csv PAYMENT data\manual\10k\payments.csv).Json.batchId
$oid1 = (Send-Csv ORDER   data\manual\10k\orders.csv).Json.batchId
"결제=$pid1 주문=$oid1"
```

---

## OPT-01. 대조 기간 (#77)

**목적**: 기간 밖의 거래는 판정하지 않고 건수만 센다. 양 끝 날짜를 포함한다.

```powershell
$r = New-ReconJob $pid1 $oid1 @{ periodFrom = '2026-11-01'; periodTo = '2026-11-01' }
Expect '상태' $r.Json.status 'SUCCESS'
"불일치 $(Get-Counts $r.Json) / 기간 밖 $($r.Json.outOfPeriodA), $($r.Json.outOfPeriodB)"
Expect 'from 만 지정하면 거부' (New-ReconJob $pid1 $oid1 @{ periodFrom = '2026-11-01' }).Code 400
Expect '뒤집힌 기간' (New-ReconJob $pid1 $oid1 @{ periodFrom = '2026-11-02'; periodTo = '2026-11-01' }).Code 400
Expect '날짜 형식' (New-ReconJob $pid1 $oid1 @{ periodFrom = '2026/11/01'; periodTo = '2026/11/01' }).Code 400
```

10k 샘플은 모두 11월 1일 거래라 불일치 `200/200/100/300`, 기간 밖 `0, 0` 이다. 거래가 없는 날짜로 바꾸면 불일치 0, 기간 밖이 커진다.

```powershell
$r = New-ReconJob $pid1 $oid1 @{ periodFrom = '2026-12-01'; periodTo = '2026-12-01' }
"불일치 $(Get-Counts $r.Json) / 기간 밖 $($r.Json.outOfPeriodA), $($r.Json.outOfPeriodB)"
```

---

## OPT-02. 부분취소·환불 순액 (#78)

**목적**: `NET` 은 `결제액 - 취소액` 과 `주문액 - 환불액` 을 비교한다.

```powershell
$np = (Send-Csv PAYMENT data\manual\net\payments.csv).Json.batchId
$no = (Send-Csv ORDER   data\manual\net\orders.csv).Json.batchId
Expect 'NET = expected-net' (Get-Counts (New-ReconJob $np $no @{ strategy = 'NET' }).Json) '40/40/20/93'
Expect 'EXACT = expected' (Get-Counts (New-ReconJob $np $no @{ strategy = 'EXACT' }).Json) '40/40/20/94'
```

```powershell
Get-Content data\manual\net\expected-net.properties, data\manual\net\expected.properties
```

취소액이 원 금액보다 크면 행 오류다.

```powershell
$f = New-TextFile 'over-cancel.csv' @(
  'payment_id,merchant_uid,amount,status,paid_at,cancel_amount',
  'p1,O-1,100,partial_cancelled,2026-11-01T10:00:00,200')
Expect '오류 행' (Send-Csv PAYMENT $f).Json.errorRows 1
```

---

## OPT-03. 중복 업로드 차단 (#79)

**목적**: 같은 파일을 두 번 올려도 데이터가 두 배가 되지 않는다.

```powershell
$r = Send-Csv PAYMENT data\manual\10k\payments.csv
Expect '재업로드는 200' $r.Code 200
Expect '기존 배치' $r.Json.batchId $pid1
Expect 'reused' $r.Json.reused True
$r = Send-Csv PAYMENT data\manual\10k\payments.csv -Force
Expect 'force 는 새 배치 201' $r.Code 201
Expect '다른 번호' ($r.Json.batchId -ne $pid1) True
```

---

## OPT-04. 재실행 이력과 처리 상태 이어받기 (#80)

**목적**: `force=true` 는 이전 Job 을 지우지 않고 `SUPERSEDED` 로 남기며, 처리해 둔 상태를 이어받는다.

```powershell
$old = (New-ReconJob $pid1 $oid1 @{ strategy = 'EXACT' }).Json.id
$m = (Invoke-Recon -Path "/api/mismatches?jobId=$old&status=OPEN&size=1").Json.content[0].id
Expect '처리' (Invoke-Recon -Method PATCH -Path "/api/mismatches/$m/status" -Body @{ status = 'RESOLVED' }).Code 200
$new = (New-ReconJob $pid1 $oid1 @{ strategy = 'EXACT'; force = $true }).Json.id
Expect '새 Job' ($new -ne $old) True
Expect '이전 Job 대체' (Invoke-Recon -Path "/api/jobs/$old").Json.status 'SUPERSEDED'
Expect '상태 이어받기' (Invoke-Recon -Path "/api/mismatches?jobId=$new&status=RESOLVED").Json.totalElements 1
Expect '대체된 Job 의 상태 변경 거부' (Invoke-Recon -Method PATCH -Path "/api/mismatches/$m/status" -Body @{ status = 'OPEN' }).Code 409
Expect '목록에서 제외' (@((Invoke-Recon -Path /api/jobs).Json.id) -contains $old) False
Expect '포함해서 보기' (@((Invoke-Recon -Path '/api/jobs?includeSuperseded=true').Json.id) -contains $old) True
```

**삭제**는 확인 값이 있어야 한다. **되돌릴 수 없다.**

```powershell
Expect 'confirm 불일치' (Invoke-Recon -Method DELETE -Path "/api/jobs/${old}?confirm=0").Code 400
Invoke-Recon -Method DELETE -Path "/api/jobs/${old}?confirm=$old" | Select-Object Code
Expect '삭제 후 조회' (Invoke-Recon -Path "/api/jobs/$old").Code 404
```

---

## OPT-05. CSV 내보내기 (#81)

```powershell
curl.exe -s -u $Auth -o data\manual\mismatches.csv "$Base/api/jobs/$new/mismatches/export"
curl.exe -s -u $Auth -o data\manual\history.csv "$Base/api/mismatch-history/export?from=2020-01-01&to=2030-12-31"
Expect '헤더 포함 줄 수' (Get-Content data\manual\mismatches.csv -Encoding UTF8).Count 801
Get-Content data\manual\mismatches.csv -Encoding UTF8 -TotalCount 4
```

**눈으로 확인**: `data\manual\mismatches.csv` 를 **엑셀로 열어** 한글 머리글(키, 유형, 상태, 사유 …)이 깨지지 않는지 본다. `=`, `+`, `-`, `@` 로 시작하는 값은 앞에 `'` 가 붙는다(수식 실행 방지).

---

## OPT-06. 날짜 경계 유예와 보류 (#83)

**목적**: 자정 직전 결제와 자정 직후 주문처럼 날짜가 갈린 거래를 잘못 누락으로 잡지 않는다.

```powershell
$cp = (Send-Csv PAYMENT data\manual\cut\payments.csv).Json.batchId
$co = (Send-Csv ORDER   data\manual\cut\orders.csv).Json.batchId
$r = New-ReconJob $cp $co @{ periodFrom = '2026-11-01'; periodTo = '2026-11-30'; graceMinutes = 30 }
$g = $r.Json.id
Expect '유예 30분 = expected' (Get-Counts $r.Json) '73/73/20/60'
Expect '보류 건수' (Invoke-Recon -Path "/api/mismatches?jobId=$g&tentative=true").Json.totalElements 66
Expect '기본 목록은 확정 건만' (Invoke-Recon -Path "/api/mismatches?jobId=$g").Json.totalElements 160
Expect '기간 없는 유예 거부' (New-ReconJob $cp $co @{ graceMinutes = 10 }).Code 400
Expect '범위를 넘는 유예' (New-ReconJob $cp $co @{ periodFrom = '2026-11-01'; periodTo = '2026-11-30'; graceMinutes = 1441 }).Code 400
```

`160` 은 `73+73+20+60 - 66` 이다(2026-12-14 실행에서 확인함).

> 알아둘 점: 보류는 "기간 끝에서 유예 안쪽"이라는 **위치**로 정해진다. 실제로 영영 안 들어오는 거래도 보류로 남으므로 대시보드의 보류 경고를 확인한다 ([리뷰 결과 R-02](../CODE-REVIEW.md)).

---

## OPT-07. 연속 추적과 자동 해소 (#84)

**목적**: 같은 기간을 새 데이터로 다시 대조하면, 사라진 불일치는 자동으로 `RESOLVED` 가 된다.

```powershell
$p1 = New-TextFile 'carry-pay-1.csv' @('payment_id,merchant_uid,amount,status,paid_at', 'p1,R-1,100,paid,2026-10-01T10:00:00')
$p2 = New-TextFile 'carry-pay-2.csv' @('payment_id,merchant_uid,amount,status,paid_at', 'p1,R-1,100,paid,2026-10-01T10:00:00', 'p2,R-2,200,paid,2026-10-01T11:00:00')
$od = New-TextFile 'carry-ord.csv' @('order_no,total_amount,status,ordered_at', 'R-1,100,PAID,2026-10-01T10:00:00', 'R-2,200,PAID,2026-10-01T11:00:00')
$a1 = (Send-Csv PAYMENT $p1).Json.batchId
$a2 = (Send-Csv PAYMENT $p2).Json.batchId
$b  = (Send-Csv ORDER $od).Json.batchId
$period = @{ periodFrom = '2026-10-01'; periodTo = '2026-10-01' }
$first = (New-ReconJob $a1 $b $period).Json
Expect '처음에는 결제 누락 1' (Get-Counts $first) '1/0/0/0'
$second = (New-ReconJob $a2 $b $period).Json
Expect '두 번째는 불일치 없음' (Get-Counts $second) '0/0/0/0'
Expect '처음 것이 자동 해소' (Invoke-Recon -Path "/api/mismatches?jobId=$($first.id)&status=RESOLVED").Json.totalElements 1
```

```powershell
$mm = (Invoke-Recon -Path "/api/mismatches?jobId=$($first.id)").Json.content[0]
(Invoke-Recon -Path "/api/mismatches/$($mm.id)/history").Json | Format-Table toStatus, changedBy, memo
```

```powershell
Expect '이전 Job 대체' (Invoke-Recon -Path "/api/jobs/$($first.id)").Json.status 'SUPERSEDED'
```

처리자는 `system:auto`, 메모는 `Job #N 에서 해소` 다. 직접 다시 실행해도 결과가 같다.

```powershell
(Invoke-Recon -Method POST -Path "/api/jobs/$($second.id)/carry-over").Json
```

---

## 결과 기록

| ID | 항목 | 결과 | 비고 |
|---|---|---|---|
| OPT-01 | 대조 기간 | PASS | 2026-12-14, H2. 기간 밖 `10043, 10057` |
| OPT-02 | NET | PASS | NET `40/40/20/93`, EXACT `40/40/20/94` |
| OPT-03 | 중복 업로드 | PASS |  |
| OPT-04 | 재실행·삭제 | PASS | 삭제 `204`, 삭제 후 `404` |
| OPT-05 | CSV (엑셀 확인) | PASS | 줄 수 801, BOM 있음, 엑셀에서 한글 확인 |
| OPT-06 | 유예·보류 | PASS | `73/73/20/60`, 보류 66, 확정 160 |
| OPT-07 | 자동 해소 | PASS | 처리자 `system:auto`, 다시 실행하면 `resolved 0` |
