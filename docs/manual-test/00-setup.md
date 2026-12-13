# 00. 준비와 실행

[목차](README.md) · 다음: [01. 기본 흐름](01-basic-flow.md)

이 장을 끝내면 앱 1개, 모의 서버 1개, 명령을 입력할 창 1개가 준비된다. 모든 명령은 **Windows PowerShell** 기준이고 **저장소 루트**에서 실행한다.

## 0-1. 창 3개를 쓴다

| 창 | 하는 일 | 끄는 법 |
|---|---|---|
| ① 앱 창 | Spring Boot 앱 실행, 로그 확인 | `Ctrl+C` |
| ② 모의 서버 창 | PortOne·Slack 흉내, 받은 요청 확인 | `Ctrl+C` |
| ③ 테스트 창 | 이 문서의 명령 입력 | 창 닫기 |

세 창 모두 아래 폴더로 이동해 둔다. 이 문서는 아직 커밋 전이라 **작업 폴더(worktree)** 에만 있다. 병합된 뒤에는 저장소 루트를 쓰면 된다.

```powershell
cd C:\jhg\Data-reconciliation-and-inconsistency-detection-system\.claude\worktrees\issue-23-wrapup
```

## 0-2. 도구 확인

```powershell
java -version
```

`21.x` 가 보여야 한다. 다른 버전이면 JDK 21 을 설치하고 `JAVA_HOME` 을 맞춘다.

```powershell
curl.exe --version
```

버전이 출력되면 된다. PowerShell 의 `curl` 은 다른 명령의 별칭이므로 항상 `curl.exe` 를 쓴다.

Docker 는 **필요 없다.** 01~06 장은 메모리 DB(H2)를 쓴다. MySQL 이 필요한 항목은 [07 장](07-mysql.md)에 따로 모았다.

## 0-3. 코드와 설정 파일 확인

```powershell
git log --oneline -1
```

`#98`(실무 화면) 병합 커밋(`Merge pull request #107`) 이후여야 한다.

작업 폴더에는 `.env` 가 없다. 예시 파일을 복사해 둔다(01~06 장은 비밀값이 필요 없다).

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
```

## 0-4. 관리자 계정 정하기

계정은 직접 정한다. **창 ①과 창 ③에 같은 값**을 넣는다. 이 값은 창을 닫으면 사라지며 파일에 저장하지 않는다.

```powershell
$env:ADMIN_USERNAME = 'manual'
```

```powershell
$env:ADMIN_PASSWORD = Read-Host '비밀번호 (8자 이상, 직접 정한 값)'
```

- 아이디: 영문·숫자·`_` 3~30자
- 비밀번호: 8자 이상. 따옴표(`"`)와 공백은 피한다

> `.env` 파일에 `ADMIN_*` 이 있어도 위 환경 변수가 우선한다. `.env` 에 `AI_ENABLED` 등 다른 설정이 있으면 함께 읽힌다.

## 0-5. 작업 폴더와 주문 수집 폴더 만들기 (창 ③)

앱이 켜지기 전에 만들어 둔다.

```powershell
New-Item -ItemType Directory -Force data\manual\drop | Out-Null
```

`data/` 는 git 에 올라가지 않는다.

## 0-6. 모의 서버 켜기 (창 ②)

```powershell
powershell -ExecutionPolicy Bypass -File docs\manual-test\mock-server.ps1
```

**기대 출력**

```text
모의 서버 시작: http://localhost:9999  (GET /payments, POST /slack)
```

## 0-7. 앱 켜기 (창 ①)

0-4 의 두 줄을 먼저 실행한 뒤, 아래 **표준 실행** 명령을 그대로 붙여 넣는다.

```powershell
.\gradlew.bat bootTestRun --args="--spring.profiles.active=test --server.port=8099 --spring.jpa.show-sql=false --recon.ingest.drop-folder=data/manual/drop --recon.ingest.portone.base-url=http://localhost:9999 --recon.ingest.portone.api-secret=mock-secret --recon.notify.channel=slack --recon.notify.slack.webhook-url=http://localhost:9999/slack --management.prometheus.metrics.export.enabled=true"
```

| 옵션 | 뜻 |
|---|---|
| `bootTestRun` + `profiles.active=test` | H2 메모리 DB 로 실행. **앱을 끄면 데이터가 모두 사라진다** (초기화 방법이기도 하다) |
| `server.port=8099` | 평소 쓰는 8085 와 겹치지 않게 |
| `recon.ingest.drop-folder` | 주문 CSV 수집 폴더 (03 장) |
| `recon.ingest.portone.*` | 실제 PortOne 대신 모의 서버를 부른다. `mock-secret` 은 가짜 값이다 |
| `recon.notify.*` | 알림을 모의 Slack 으로 보낸다 (04 장) |
| `management.prometheus...` | 지표 주소를 연다 (04 장) |

**기대 결과**: 로그에 `Started ReconApplication` 이 보이고, 처음 켠 경우 `ADMIN 계정 'manual' 을 만들었습니다` 가 보인다. 진행 표시가 `80% EXECUTING` 에서 멈춘 것처럼 보이는 것은 **정상**이다(앱이 실행 중).

> ADMIN 계정 생성 로그가 나오기 전에 요청을 보내면 `401` 이 된다. 로그를 보고 시작한다.

## 0-8. 도우미 불러오기 (창 ③)

```powershell
Set-ExecutionPolicy -Scope Process Bypass -Force
```

(이 창에만 적용되고 창을 닫으면 원래대로 돌아간다.)

```powershell
. .\docs\manual-test\helpers.ps1
```

**기대 출력**: `helpers 준비 완료: http://localhost:8099 (계정 manual)`

도우미가 제공하는 명령:

| 명령 | 뜻 |
|---|---|
| `Invoke-Recon -Method POST -Path /api/... -Body @{...}` | API 호출. `.Code`(상태), `.Json`(본문) 을 돌려준다 |
| `Send-Csv PAYMENT <파일> [-Force]` | CSV 업로드 |
| `New-ReconJob <결제배치> <주문배치> @{...}` | 대조 실행 |
| `Get-Counts <job>` | `누락A/누락B/중복/값차이` 문자열 |
| `Expect '이름' 실제 기대` | `PASS` / `FAIL` 출력 |
| `New-TextFile <이름> <줄 목록>` | `data\manual` 아래에 시험 파일 생성 |

### 연결 확인

```powershell
Expect '로그인된 요청' (Invoke-Recon -Path /api/uploads).Code 200
Expect '비로그인 요청' (Invoke-Recon -Path /api/uploads -Anonymous).Code 401
```

두 줄 모두 `PASS` 여야 다음 장으로 간다.

## 0-9. 샘플 데이터 만들기 (창 ③, 한 번만)

```powershell
.\gradlew.bat generateSample -Psize=10000 -PoutDir=data/manual/10k
```

```powershell
.\gradlew.bat generateSample -Psize=2000 -PpartialCancelRate=0.05 -PoutDir=data/manual/net
```

```powershell
.\gradlew.bat generateSample -Psize=2000 -PcutoffRate=0.05 -PoutDir=data/manual/cut
```

| 폴더 | 쓰는 곳 | 정답 파일 |
|---|---|---|
| `10k` | 01, 02, 04, 06 장 | `expected.properties` |
| `net` | 02 장 NET | `expected-net.properties` (NET 정답), `expected.properties` (EXACT 정답) |
| `cut` | 02 장 유예 | `expected.properties` (`tentative` 포함) |

정답 확인:

```powershell
Get-Content data\manual\10k\expected.properties
```

`missing_in_a=200`, `missing_in_b=200`, `duplicate=100`, `value_diff=300` 이 있어야 한다. 시드가 고정이라 몇 번 만들어도 같다.

## 0-10. 처음부터 다시 하려면

1. 창 ① 에서 `Ctrl+C`
2. `0-7` 명령으로 다시 켠다 (DB 가 비워진다)
3. 창 ③ 은 그대로 써도 된다. 저장해 둔 변수(`$pid1` 등)는 새 DB 에서 의미가 없으므로 각 장의 첫 블록부터 다시 실행한다

## 0-11. 자주 막히는 곳

| 증상 | 원인과 해결 |
|---|---|
| 모든 요청이 `401` | 창 ①과 ③의 비밀번호가 다르다. 두 창에서 0-4 를 다시 하고 앱을 재시작, 도우미도 다시 불러온다 |
| `Code 0` 또는 `Failed to connect` | 앱이 아직 안 떴거나 꺼졌다. 창 ① 로그 확인 |
| `Port 8099 was already in use` | 이전에 띄운 앱이 남아 있다. `netstat -ano \| findstr :8099` 로 PID 를 확인하고 본인이 띄운 것이면 끈다 |
| `Expect` 를 찾을 수 없다 | `. .\docs\manual-test\helpers.ps1` 에서 맨 앞 점을 빠뜨렸다 |
| 한글이 깨진다 | 도우미를 불러온 창에서 실행했는지 확인. 그래도 깨지면 `chcp 65001` |
| 모의 서버가 `액세스가 거부` | `-Port 9998` 로 바꾸고 0-7 의 `9999` 세 곳도 바꾼다 |
| `bootTestRun` 이 컴파일 오류 | `git status` 로 수정 중인 소스가 없는지 확인 |
