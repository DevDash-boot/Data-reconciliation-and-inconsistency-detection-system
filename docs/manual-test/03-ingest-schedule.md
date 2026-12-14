# 03. 원천 수집과 정기 대조 (#17, #85, #86)

[목차](README.md) · 이전: [02. 대조 옵션](02-reconcile-options.md) · 다음: [04. 알림과 지표](04-notify-metrics.md)

**모의 서버(창 ②)가 켜져 있어야 한다.** 실제 PortOne 계정으로는 확인한 적이 없다.

---

## ING-01. 주문 폴더 수집 (#85)

**규칙**: `orders_yyyyMMdd.csv` 를 읽는다. 같은 이름의 `.ctl`(`rows=`, `amount_sum=`)이 있으면 건수·합계를 대조하고, 다르면 배치를 만들지 않는다.

```powershell
New-TextFile 'drop\orders_20261101.csv' @('order_no,total_amount,status,ordered_at', 'D20261101-1,100,PAID,2026-11-01T10:00:00', 'D20261101-3,300,PAID,2026-11-01T11:00:00')
New-TextFile 'drop\orders_20261101.ctl' @('rows=2', 'amount_sum=400')
New-TextFile 'drop\orders_20261102.csv' @('order_no,total_amount,status,ordered_at', 'D20261102-1,100,PAID,2026-11-02T10:00:00')
New-TextFile 'drop\orders_20261102.ctl' @('rows=5', 'amount_sum=100')
```

```powershell
$r = Invoke-Recon -Method POST -Path '/api/ingest?type=ORDER&from=2026-11-01&to=2026-11-01'
$ob = $r.Json.batchId
Expect '새 배치' $r.Code 201
Expect '행 수' $r.Json.validRows 2
Expect '같은 내용 재수집' (Invoke-Recon -Method POST -Path '/api/ingest?type=ORDER&from=2026-11-01&to=2026-11-01').Code 200
$r = Invoke-Recon -Method POST -Path '/api/ingest?type=ORDER&from=2026-11-02&to=2026-11-02'
Expect '통제 건수 불일치' $r.Code 502
$r.Json.message
Expect '파일 없음' (Invoke-Recon -Method POST -Path '/api/ingest?type=ORDER&from=2026-11-03&to=2026-11-03').Code 502
Expect '31일 초과' (Invoke-Recon -Method POST -Path '/api/ingest?type=ORDER&from=2026-01-01&to=2026-03-01').Code 400
```

---

## ING-02. PortOne 수집 (모의) (#85)

```powershell
$r = Invoke-Recon -Method POST -Path '/api/ingest?type=PAYMENT&from=2026-11-01&to=2026-11-01'
$pb = $r.Json.batchId
Expect '새 배치' $r.Code 201
Expect '행 수' $r.Json.validRows 2
```

**창 ② 확인**: `[portone] 2026-11-01T00:00+09:00 ~ … : 2건 (Authorization 있음)` 이 찍힌다.

```powershell
$j = New-ReconJob $pb $ob
Expect '수집한 배치로 대조 (결제누락 1, 주문누락 1)' (Get-Counts $j.Json) '1/1/0/0'
```

```powershell
(Invoke-Recon -Path /api/uploads).Json | Select-Object -First 3 | Format-Table id, type, origin, periodFrom, periodTo, verified
```

**모의 서버를 끄고** 다시 수집하면 4회 시도 후 `502` 가 된다(약 7초). 확인 후 모의 서버를 다시 켠다.

```powershell
Invoke-Recon -Method POST -Path '/api/ingest?type=PAYMENT&from=2026-11-05&to=2026-11-05' | Select-Object Code, Text
```

> 실제 PortOne 으로 확인하려면: `PORTONE_API_SECRET` 을 `.env` 에 넣고 `portone.base-url`, `api-secret` 옵션을 빼고 실행한다. **테스트 채널 키**만 쓴다. 100건이 넘는 기간으로 시험해 건수가 맞는지 반드시 본다([리뷰 결과 R-05](../CODE-REVIEW.md)).

---

## SCH-01. 날짜 단위 정기 대조 (#86)

어제까지의 주문 파일을 만든 뒤 **앱을 다시 켠다**. 시작할 때 지난 날짜를 채운다(catch-up).

```powershell
foreach ($n in 1..5) {
  $d = (Get-Date).AddDays(-$n)
  $day = $d.ToString('yyyyMMdd'); $iso = $d.ToString('yyyy-MM-dd')
  New-TextFile "drop\orders_$day.csv" @('order_no,total_amount,status,ordered_at', "D$day-1,100,PAID,${iso}T10:00:00", "D$day-3,300,PAID,${iso}T11:00:00") | Out-Null
  New-TextFile "drop\orders_$day.ctl" @('rows=2', 'amount_sum=400') | Out-Null
}
Get-ChildItem data\manual\drop
```

창 ① 에서 `Ctrl+C` 후 아래로 켠다.

```powershell
.\gradlew.bat bootTestRun --args="--spring.profiles.active=test --server.port=8099 --spring.jpa.show-sql=false --recon.ingest.drop-folder=data/manual/drop --recon.ingest.portone.base-url=http://localhost:9999 --recon.ingest.portone.api-secret=mock-secret --recon.schedule.enabled=true --recon.schedule.mode=DAILY_PERIOD --recon.schedule.catch-up-days=2"
```

**로그 기대**: `[SCHEDULE] <그저께> 대조 완료`, `[SCHEDULE] <어제> 대조 완료`

```powershell
$runs = (Invoke-Recon -Path /api/scheduled-runs).Json
$runs | Format-Table runDate, status, jobId, attempts, lastError
Expect '성공 2건' @($runs | Where-Object status -eq 'SUCCESS').Count 2
```

```powershell
$last = $runs | Select-Object -Last 1
$job = (Invoke-Recon -Path "/api/jobs/$($last.jobId)").Json
Expect '어제 결과 (결제누락 1, 주문누락 1)' (Get-Counts $job) '1/1/0/0'
"기간 $($job.periodFrom) ~ $($job.periodTo), 유예 $($job.graceMinutes)분"
```

**앱을 한 번 더 재시작**해도 성공한 날짜는 다시 실행하지 않는다(`attempts` 가 그대로, 단 H2 는 데이터가 지워지므로 이 확인은 [07 장 MySQL](07-mysql.md)에서 한다).

**실패 기록 확인**: 어제 파일을 지우고 앱을 다시 켜면 어제가 `FAILED` 와 사유로 남는다. **그저께도 `FAILED` 가 된다.** 유예(기본 30분) 때문에 그저께를 대조할 때 다음 날(어제) 파일까지 읽기 때문이다. H2 는 재시작하면 앞서 성공한 기록이 지워져 그저께부터 다시 실행한다. 두 날짜의 사유에는 없는 파일 이름(어제 파일)이 찍힌다.

---

## SCH-02. 최근 배치 주기 대조 (#17)

앱을 아래로 다시 켠다. 20초마다 실행한다.

```powershell
.\gradlew.bat bootTestRun --args="--spring.profiles.active=test --server.port=8099 --spring.jpa.show-sql=false --recon.schedule.enabled=true --recon.schedule.cron='*/20 * * * * *'"
```

배치가 없으면 로그에 `[SCHEDULE] 결제 또는 주문 배치가 없어 건너뜁니다`. 그다음 창 ③ 에서 올린다.

```powershell
Send-Csv PAYMENT data\manual\10k\payments.csv | Select-Object Code
Send-Csv ORDER data\manual\10k\orders.csv | Select-Object Code
```

40초쯤 기다리면 `[SCHEDULE] Job #1 SUCCESS (새로 실행)`, 다음 회차부터 `(기존 결과 재사용)` 이 찍힌다.

```powershell
Expect 'Job 은 하나만' @((Invoke-Recon -Path /api/jobs).Json).Count 1
```

끝나면 앱을 **표준 실행**(0-7)으로 되돌린다.

---

## 결과 기록

| ID | 항목 | 결과 | 비고 |
|---|---|---|---|
| ING-01 | 폴더 수집 | PASS | 2026-12-14, H2. 통제 건수 불일치는 `502` 와 사유 |
| ING-02 | PortOne 모의 | PASS | 모의 서버를 끄면 `502`, 실제 PortOne 은 호출하지 않음 |
| SCH-01 | 날짜 정기 대조 | PASS | 그저께·어제 성공. 어제 파일을 지우면 두 날짜 `FAILED` |
| SCH-02 | 최근 배치 주기 대조 | PASS | Job 1개, 다음 회차는 기존 결과 재사용. 콘솔 한글 로그가 깨져 보임 |
| 실계정 | 실제 PortOne | BLOCKED | 키 없음 |
