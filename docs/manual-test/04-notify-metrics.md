# 04. 알림과 운영 지표 (#82)

[목차](README.md) · 이전: [03. 수집과 정기 대조](03-ingest-schedule.md) · 다음: [05. AI 보조](05-ai.md)

앱은 **표준 실행**(0-7)으로 새로 켜고, 모의 서버를 켜 둔다.

---

## NTF-01. 불일치 급증·금액 차이 알림

| 규칙 | 기본 조건 |
|---|---|
| `MISMATCH_SPIKE` | 보류를 뺀 OPEN 100건 이상, 또는 직전 같은 전략 Job 보다 50% 이상 증가(10건 이상) |
| `AMOUNT_GAP` | `VALUE_DIFF` 금액 차이 절댓값 합계 100,000 이상 |
| `JOB_FAILED` | Job 실패 |

```powershell
$pid1 = (Send-Csv PAYMENT data\manual\10k\payments.csv).Json.batchId
$oid1 = (Send-Csv ORDER   data\manual\10k\orders.csv).Json.batchId
$j = (New-ReconJob $pid1 $oid1).Json
"Job #$($j.id)"
```

**창 ② 기대**: 몇 초 안에 `[slack]` 줄이 찍힌다. 급증 알림 1줄은 반드시, 금액 차이 알림은 합계가 100,000 이상일 때 1줄 더.

- `Job #N 불일치 급증: OPEN 800건 … /mismatches?jobId=N`
- `Job #N 금액 차이 합계 … (M건)`

**확인할 점**: 메시지에 **건수·금액·링크만** 있고 주문번호 등 개별 거래 정보가 없어야 한다.

같은 요청을 다시 보내면(재사용) 알림이 **다시 오지 않는다.**

```powershell
(New-ReconJob $pid1 $oid1).Json.reused
```

---

## NTF-02. 알림 전송이 실패해도 대조는 성공

모의 서버(창 ②)를 `Ctrl+C` 로 끈 뒤 실행한다.

```powershell
$r = New-ReconJob $pid1 $oid1 @{ force = $true }
Expect '알림 실패와 무관하게 성공' $r.Json.status 'SUCCESS'
```

**창 ① 기대**: `알림 전송 실패 rule=MISMATCH_SPIKE job=N: …Exception`. 로그에 **webhook 주소가 나오면 안 된다.** 확인 후 모의 서버를 다시 켠다.

---

## NTF-03. 실제 Slack / 메일 (선택)

- Slack: 테스트 채널의 Incoming Webhook 주소를 `.env` 의 `SLACK_WEBHOOK_URL` 에, `NOTIFY_CHANNEL=slack` 을 넣고 0-7 의 `recon.notify.*` 두 옵션을 빼고 실행한다
- 메일: `.env` 에 `NOTIFY_CHANNEL=mail`, `NOTIFY_MAIL_TO`, `spring.mail.host/port/username/password` 를 넣는다
- 주소·비밀번호는 캡처나 문서에 남기지 않는다. 해 보지 못하면 BLOCKED 로 적는다

---

## MET-01. Prometheus 지표

```powershell
Expect '비로그인 거부' (Invoke-Recon -Path /actuator/prometheus -Anonymous).Code 401
$m = (Invoke-Recon -Path /actuator/prometheus).Text
Expect '지표 열림' ($m.Length -gt 0) True
$m -split "`n" | Select-String '^recon_'
```

**기대**: `recon_job_duration_seconds_*`, `recon_job_mismatches_total`, `recon_mismatch_open`, `recon_ingest_rows_total` 이 보인다.

`PROMETHEUS_ENABLED` 를 켜지 않은 실행에서는 `404` 다.

---

## 결과 기록

| ID | 항목 | 결과 | 비고 |
|---|---|---|---|
| NTF-01 | 모의 Slack 알림 | PASS | 2026-12-14, H2. 급증 알림 1줄(10k 의 금액 차이 합계 74,500 은 기준 미만), 재사용 시 재전송 없음 |
| NTF-02 | 전송 실패 | PASS | `ResourceAccessException` 경고, 대조는 `SUCCESS`, webhook 주소 미노출 |
| NTF-03 | 실제 Slack/메일 | BLOCKED | 선택 항목, 실제 주소 없음 |
| MET-01 | 지표 | PASS | 비로그인 `401`, `recon_*` 지표 4종 확인 |
