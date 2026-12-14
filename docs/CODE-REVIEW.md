# 코드 리뷰 결과 (2026-12-13, #98 반영 코드)

[문서 색인](README.md) · [수동 테스트](manual-test/README.md)

## 범위와 방법

- 읽은 것: `job`, `matching`, `upload`, `source`, `ingest`, `schedule`, `retention`, `mismatch`(상태·조회·내보내기·화면·AI 보조), `notification`, `metrics`, `dashboard`, `ai`, `auth`, `user`, 보안·설정 파일, 마이그레이션
- 덜 본 것: `generator`, `perf`, 엔티티·DTO 일부, 테스트 코드
- 실행 확인: H2 앱에 API 요청을 보내 주요 기능을 확인했다. MySQL, 실제 PortOne·Slack·메일·AI 서버는 확인하지 않았다
- R-01 수정: #108, PR #109. R-02~R-04, R-06~R-11 수정: #116
- **2026-12-14 에 R-05 를 뺀 항목을 처리했다.** R-05 는 PortOne 테스트 계정이 필요해 남아 있다. 상세의 "위치·원인·제안"은 고치기 전 기준이다.

## 요약

| ID | 심각도 | 내용 | 확인 방법 |
|---|---|---|---|
| R-01 | 높음 (해결) | 긴 값이 한 행만 있어도 업로드 전체가 500 | 실행으로 재현, 테스트 추가 |
| R-02 | 중간 (완화) | 보류(tentative)가 영구히 남을 수 있다 | 코드 |
| R-03 | 중간 (해결) | 손으로 다시 대조하면 OPEN 불일치가 겹쳐 보인다 | 코드 |
| R-04 | 중간 (해결) | `/api/**` CSRF 미적용 | 코드 |
| R-05 | 중간 | PortOne 응답 해석을 실제로 확인하지 않았다 | 미확인 |
| R-06 | 낮음 (해결) | 업로드 이력 API 에 페이지가 없다 | 코드 |
| R-07 | 낮음 (해결) | 빌드 산출물 `out/` 과 `.idea/` 가 git 에 올라가 있다 | `git ls-files` |
| R-08 | 낮음 (해결) | `perf` 프로필이 확인 없이 데이터를 지운다 | 코드 |
| R-09 | 낮음 (해결) | 불일치 목록의 발견 시각에 마이크로초가 보인다 | 코드 |
| R-10 | 낮음 (해결) | AI 꺼짐 안내 문구가 옛 설정을 가리킨다 | 코드 |
| R-11 | 낮음 (해결) | `@EnableScheduling` 이 두 곳에 있다 | 코드 |

## 상세

### R-01. 긴 값 → 500, 파일 전체 적재 실패 (해결)
- 위치: `upload/CsvTable.java`, `upload/PaymentCsvMapper.java`, `upload/OrderCsvMapper.java`, `upload/UploadService.java`
- 원인: `merchant_uid`, `order_no`, `payment_id` 는 `varchar(100)`, `status` 는 `varchar(20)` 인데 길이를 검사하지 않아 DB 가 INSERT 를 거부했고 트랜잭션 전체가 롤백됐다
- 해결: 매퍼에서 길이를 검사해 행 오류(`RowError`)로 모은다. 255자를 넘는 파일 이름은 잘라 저장한다
- 확인: `CsvMapperTest`, `UploadServiceTests` 에 테스트 2개 추가 (고치기 전 실패, 고친 뒤 통과). H2 기준이며 MySQL 로는 확인하지 않았다

### R-02. 보류가 영구히 남는다
- 위치: `matching/GraceWindow.java` `mark`
- 기간 끝에서 유예 안쪽의 짝 없는 건을 위치만으로 보류 처리한다. 다음 날 데이터를 받은 뒤에도 짝이 없는 **진짜 누락**이 `tentative=true` 로 남아 기본 목록, 대시보드, 알림에서 빠진다
- 제안: 다음 날 재대조에서도 짝이 없으면 확정으로 바꾸는 규칙, 또는 보류 건수를 눈에 띄게 알리기. 판정이 현재 시각에 의존하지 않게 해야 한다
- **처리(#116)**: 판정 규칙은 그대로 두고, 보류 건이 있으면 대시보드에 경고와 목록 링크를 보인다. 보류 건이 기본 목록·알림에서 빠지는 것은 같다

### R-03. 수동 재대조의 중복 표시
- 위치: `job/ReconciliationJobService.java`, `mismatch/MismatchQueryRepositoryImpl.java`
- 같은 기간을 새 파일(새 배치)로 대조하면 `jobKey` 가 달라 이전 Job 이 `SUCCESS` 로 남는다. Job 을 고르지 않은 목록·대시보드·`recon.mismatch.open` 에서 남은 OPEN 이 두 번 센다. 정기 대조만 `replace()` 를 부른다
- 제안: 같은 `scope_key` 의 새 Job 이 성공하면 직전 Job 을 대체 처리할지 정한다
- **처리(#116)**: 같은 전략·기간의 새 Job 이 이어받기를 마치면 직전 Job 을 `SUPERSEDED` 로 바꾼다. 기간 없이 실행한 Job 은 비교 범위가 없어 그대로다

### R-04. CSRF
- 위치: `common/config/SecurityConfig.java`
- 화면은 세션 로그인인데 화면이 부르는 `/api/**` 는 CSRF 검사를 하지 않는다. `POST /api/ingest`(본문 없음), `POST /api/uploads`(multipart)는 다른 사이트의 폼으로도 보낼 수 있는 형태다. 브라우저의 `SameSite=Lax` 기본값이 막아 주지만 서버가 보장하지 않는다. 공격 재현은 하지 않았다
- 제안: 세션 쿠키에 `SameSite=Lax` 를 명시하거나, 세션 인증 요청에는 CSRF 토큰을 요구한다
- **처리(#116)**: 세션으로 로그인한 요청과 브라우저 요청(`Origin` 헤더 있음)은 `/api/**` 라도 CSRF 토큰을 요구한다. `curl -u` 같은 호출은 그대로 된다

### R-05. PortOne 연동 미확인
- 위치: `ingest/PortOnePaymentFetcher.java`
- `page.totalCount` 를 "조건에 맞는 전체 건수"로 해석한다. 다른 뜻이면 100건 넘는 수집이 완전성 검증에서 실패한다. 테스트 채널로 100건 초과를 확인해야 한다

### R-06. 업로드 이력 전체 조회
- 위치: `upload/UploadController.java` `list` — `findAll` 이라 배치가 쌓일수록 응답과 화면이 커진다
- **처리(#116)**: `limit`(기본 200, 최대 1000)만큼 최신 것부터 준다

### R-07. 추적 중인 산출물
- `out/production/resources/application*.yml` 은 옛 IDE 빌드 산출물이다. `${...}` 자리표시자만 있고 비밀값은 없지만, 쓰지 않는 설정(`KAKAO_*`, `JWT_*` 등)이 남아 혼란을 준다. `.idea/compiler.xml` 도 `.gitignore` 와 어긋난다
- 제안: `git rm --cached -r out .idea`
- **처리(#116)**: `out/`, `.idea/` 를 git 추적에서 뺐다 (파일은 디스크에 남는다)

### R-08. 성능 프로필의 삭제
- 위치: `perf/PerfRunner.java` — 실행하면 원천·배치·Job·불일치·이력을 지운다. 대상 DB 이름을 확인하는 장치가 없다
- 제안: 확인 옵션(`--perf.confirm=<DB 이름>`)이 없으면 중단
- **처리(#116)**: `--perf.confirm=<DB 이름>` 이 지금 접속한 DB 와 같아야 시작한다

### R-09. 발견 시각 표시
- `mismatch/MismatchViewController.java` `list` — 상세 화면의 이력처럼 소수점 이하를 잘라야 한다
- **처리(#116)**: 목록과 상세의 발견 시각에서 소수점 이하를 잘랐다

### R-10. 안내 문구
- `templates/mismatch-detail.mustache` — `AI_ENABLED, ANTHROPIC_API_KEY` 라고 안내하지만 기본 제공자는 Ollama 라 키가 필요 없다
- **처리(#116)**: 안내를 `AI_ENABLED, AI_PROVIDER` 로 바꿨다

### R-11. 스케줄링 활성화 중복
- `ReconApplication` 과 `common/config/SchedulingConfig` 양쪽에 있다. 뒤쪽의 조건(`recon.schedule.enabled`)은 효과가 없다. 동작에는 문제 없다
- **처리(#116)**: `SchedulingConfig` 를 지웠다. 보존 기간 정리 등이 쓰는 `ReconApplication` 의 활성화는 그대로다

## 잘 지켜지고 있는 것

- 판정 로직(`matching`)은 Spring 에 의존하지 않는 순수 코드이고 결과가 키 순서로 고정된다
- Job 동시 실행은 `active_key` UNIQUE 로 DB 가 막고, 상태 변경은 전이 검증 뒤 이력을 남긴다
- SQL 은 값 바인딩을 쓰고, CSV 내보내기는 수식 주입을 막는다
- 알림 실패가 Job 결과에 영향을 주지 않고, webhook 주소를 로그에 남기지 않는다
- AI 프롬프트는 업로드 데이터를 지시로 따르지 않도록 구분한다

## 남은 일

1. R-05 (PortOne 테스트 계정 필요)
2. R-02 를 더 고치려면 "다음 날 재대조에서도 짝이 없으면 확정" 규칙을 정해야 한다
