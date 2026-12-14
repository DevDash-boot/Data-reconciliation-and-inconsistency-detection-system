# 11. AI 보조 기능

> 원칙: [ADR-009](wiki-8-adr.md) — AI 는 대조 판정 밖에서 보조만 한다. 판정은 규칙 엔진이 하고, AI 결과는 사람이 확인하는 **제안** 이다.

## 1. 전체 구조

```
                 ┌──────────── 판정 (규칙 엔진, 결정적) ────────────┐
CSV ─▶ upload ─▶ │ ReconciliationEngine(MatchingStrategy) ─▶ mismatch │
   ▲             └──────────────────────────┬────────────────────────┘
   │                                        │ 읽기만
   │ (5) 컬럼 매핑 제안           ┌─────────▼──────────┐
   │                              │  AI 보조 (ai 패키지) │ ── Ollama(로컬) 또는 Claude API
   └──────────────────────────────│  (1) 원인 분석       │
                                  │  (2) Job 요약        │
                                  │  (3) 자연어 검색     │
                                  │  (4) 원인 패턴 묶기  │
                                  └─────────┬──────────┘
                                            │ 제안
                                  사람이 확인 ─▶ 기존 API (상태 변경, 업로드)
```

| # | 기능 | 이슈 | 쓰기 동작 | AI 가 보는 데이터 |
|---|---|---|---|---|
| 1 | 불일치 원인 분석과 처리 제안 | #67 | 분석 결과 저장(캐시)만 | 불일치 1건: 유형, 매칭 키, diff, 상태, 메모, 처리 이력 |
| 2 | Job 결과 요약 | #68 | 요약문 저장만 | 집계 숫자만 (이번 Job, 직전 Job) |
| 3 | 자연어 검색 | #69 | 없음 | 사용자가 입력한 문장, 오늘 날짜 |
| 4 | 원인 패턴 묶기 | #70 | 없음 (일괄 변경은 사람이) | 그룹별 대표 샘플 몇 건 |
| 5 | CSV 컬럼 매핑 제안 | #71 | 없음 (적용은 사람이) | 헤더와 앞 몇 행 |

## 2. 공통: AI 클라이언트 (`com.example.recon.ai`)

| 클래스 | 역할 |
|---|---|
| `AiClient` | 인터페이스. `ask(system, user, 응답 타입)` → 응답 record. 기능 코드는 이것만 안다 |
| `OllamaAiClient` | 로컬 모델(Ollama `/api/chat`). 응답 record 에서 만든 JSON 스키마를 `format` 으로 넘기고, 응답을 엄격하게 읽는다 (기본) |
| `JsonSchemas` | 응답 record → JSON 스키마 (Ollama 용) |
| `ClaudeAiClient` | 공식 Java SDK(`com.anthropic:anthropic-java`) 구현. structured outputs 로 응답을 record 로 받는다 |
| `DisabledAiClient` | 꺼져 있을 때. `ask` 를 부르면 `AiUnavailableException` |
| `AiConfig` | 설정을 보고 둘 중 하나를 빈으로 만든다 |

- 제공자: `recon.ai.provider` = `ollama`(기본, 무료) 또는 `claude` ([ADR-010](wiki-8-adr.md))
- Ollama 모델: `qwen2.5:7b` (`OLLAMA_MODEL` 로 변경). 응답 형식이 자주 틀리면 더 큰 모델(예: `qwen2.5:14b`)을 쓴다
- Ollama 응답에서 필드가 빠지거나 null 이거나 enum 값이 틀리면 `AiCallException` (Claude 는 스키마를 서버가 보장)
- Claude 모델: `claude-opus-5-5` (`recon.ai.claude.model`). 거절(refusal) 대비로 서버 측 fallback(`fallbacks: "default"`)을 켠다. 그래도 거절되면 `AiCallException`
- 오류 응답: 꺼져 있으면 **503 `AI_DISABLED`**, 호출 실패·거절·응답 잘림은 **502 `AI_ERROR`**
- DB 트랜잭션 안에서 AI 를 부르지 않는다. (호출이 수 초 걸려도 커넥션을 붙잡지 않도록)

### 설정

무료(로컬, 기본):

```bash
# 1) https://ollama.com 에서 Ollama 설치 (설치하면 서버가 11434 포트로 뜬다)
# 2) 모델 받기 (약 4.7GB)
ollama pull qwen2.5:7b
```

```properties
# .env
AI_ENABLED=true
AI_PROVIDER=ollama
# OLLAMA_BASE_URL=http://localhost:11434
# OLLAMA_MODEL=qwen2.5:7b
```

유료(Claude):

```properties
AI_ENABLED=true
AI_PROVIDER=claude
ANTHROPIC_API_KEY=sk-ant-...
```

`AI_ENABLED` 가 false 이거나, claude 인데 키가 없으면 꺼진다. 꺼져 있으면 AI 버튼·입력창이 보이지 않고 나머지 기능은 그대로다.
Ollama 를 켜 두었는데 서버가 떠 있지 않으면 버튼은 보이고, 누르면 502 (`ollama serve` 확인 안내)가 난다.

### 보내는 데이터

- `ollama`: 위 표의 "AI 가 보는 데이터" 가 `OLLAMA_BASE_URL` 의 Ollama 서버로만 간다. 기본값(localhost)이면 PC 밖으로 나가지 않는다.
- `claude`: 같은 데이터가 Anthropic API 로 전송된다. 매칭 키(주문번호), 금액, 상태가 포함될 수 있다. 실제 운영 데이터에 켜기 전에 데이터 반출 정책을 확인한다.

## 3. 기능별 설계

### (1) 불일치 원인 분석과 처리 제안 (#67)

- API
  - `POST /api/mismatches/{id}/ai-analysis?refresh=false` (ADMIN) — 분석. 이미 결과가 있으면 AI 를 다시 부르지 않고 저장된 결과를 준다. `refresh=true` 면 다시 분석
  - `GET /api/mismatches/{id}/ai-analysis` (USER) — 저장된 결과. 없으면 204
- 응답 스키마 (`MismatchAnalysisResult`)

  | 필드 | 값 |
  |---|---|
  | `cause` | 추정 원인 (2문장 이내) |
  | `evidence` | 판단에 쓴 값 인용 |
  | `recommendation` | `RESOLVED` / `KEEP_OPEN` (AI 가 `IGNORED` 로 답해도 `KEEP_OPEN` 으로 저장하고 확신도는 `LOW`, #111. 그룹 권장 처리도 같다) |
  | `confidence` | `LOW` / `MEDIUM` / `HIGH` |

- 저장: `mismatch_ai_analysis` (불일치당 1행, `mismatch_id` UNIQUE, FK 없음 — 이력 테이블과 같은 이유). Job 을 force 재실행하면 `JobCleanup` 이 함께 지운다
- 화면: 불일치 상세에 "AI 원인 분석" 영역. 결과에 "AI 추정" 표시. 권장 상태는 버튼이 아니라 글로만 보여 준다

### (2) Job 결과 요약 (#68)

- 이번 Job 과 직전 성공 Job 의 `JobSummary`, 유형별 건수, 일별 추이를 서버가 계산해서 넘긴다
- AI 는 변화의 의미를 문장으로 설명한다. 응답의 숫자는 화면에 쓰지 않고, 숫자 표는 서버 값으로 그린다
- Job 완료 시 자동 생성은 `recon.ai.job-summary.auto` (기본 false). 수동: `POST /api/jobs/{id}/ai-summary`
- AI 호출이 실패해도 Job 은 `SUCCESS` 그대로
- 구현: Job 커밋 뒤 `JobSucceededEvent` 를 발행하고, `JobAiSummaryListener` 가 비동기(`@Async`)로 받는다. Job API 응답은 AI 를 기다리지 않는다
- 일별 추이는 Job 하나 안에서는 의미가 없어서 전체 Job 의 최근 14일 발견 건수를 참고 정보로 넘긴다
- 화면: 대시보드 상단 카드 (고른 Job, 없으면 가장 최근 성공 Job). AI 가 꺼져 있고 요약도 없으면 숨긴다

### (3) 자연어 검색 (#69)

- 문장 → `MismatchSearchCriteria`(jobId, type, status, keyword, from, to). SQL 은 만들지 않는다
- 오늘 날짜를 함께 넘겨 "지난주" 같은 상대 날짜를 계산하게 한다
- 서버가 다시 검증: 없는 enum 값·숫자가 아닌 Job 번호·형식이 틀린 날짜는 버리고, from > to 면 기간 조건을 통째로 뺀다. 버린 조건과 필터로 표현 못 한 요청(금액 범위 등)은 `warnings` 로 보여 준다
- API: `GET /api/mismatches/ai-search?q=` (조회라서 USER 도 사용). 문장은 200자까지
- AI 응답의 모든 필드는 문자열이고 "조건 없음" 은 빈 문자열이다 (스키마에서 null 대신)
- 화면은 변환된 필터를 폼에 채워 보여 주고, 사용자가 고친 뒤 검색한다

### (4) 원인 패턴 묶기 (#70)

- 1단계(규칙, `MismatchGroupKey`): OPEN 불일치만 대상. 모든 불일치는 정확히 한 그룹에 들어간다

  | 유형 | 그룹 키 |
  |---|---|
  | MISSING_IN_A / MISSING_IN_B | 유형 하나 |
  | DUPLICATE | 중복이 있는 쪽: `A`, `B`, `AB` |
  | VALUE_DIFF | 다른 필드 조합(이름순) + 금액 방향(`a>b`, `a<b`) + 상태 값 쌍. 예: `VALUE_DIFF:amount(a<b)+status(CANCELLED/PAID)` |

- 그룹은 저장하지 않고 매번 계산한다 (상태가 바뀌면 바로 반영). AI 이름만 `mismatch_group_label`(job_id + group_key)에 저장
- 2단계(AI): 그룹마다 대표 샘플 최대 5건의 **diff 만** 보내(매칭 키는 보내지 않음) 이름·설명·권장 처리를 받는다. 한 번에 최대 30개 그룹. 요청하지 않은 그룹 키로 온 답은 버린다
- 화면: `/jobs/{id}/groups` (대시보드 최근 Job 의 "그룹" 링크)
- 그룹 선택 → 기존 일괄 상태 변경 API(최대 1000건). 1000건을 넘으면 나눠 처리하라고 안내

### (5) CSV 컬럼 매핑 제안 (#71)

- 헤더가 표준과 정확히 같으면 AI 를 부르지 않는다 (기존 동작 그대로, AI 가 꺼져 있어도 된다)
- 다르면 헤더와 앞 최대 3행(값은 40자까지)을 보내 `표준 컬럼 → 파일 컬럼` 매핑을 제안받는다
- 서버가 제안을 다시 검증: 파일에 없는 컬럼, 두 번 쓴 파일 컬럼, 모르는 표준 컬럼은 버리고 `warnings` 로 알린다. 대응을 못 찾은 표준 컬럼은 `missing`
- 제안 API 는 적재하지 않는다. 사용자가 확인한 매핑을 업로드 요청의 `mapping` 으로 보내야 적용된다
- 매핑은 헤더 이름과 순서만 바꾼다. 값은 기존 행 검증을 그대로 거치므로 **값 형식(금액, 날짜, 상태)은 표준과 같아야 한다**
- 필수 컬럼이 빠진 매핑, 한 파일 컬럼을 두 번 쓰는 매핑, 파일에 없는 컬럼·같은 이름이 여러 개인 컬럼을 가리키는 매핑은 파일 전체를 400 으로 거부
- 화면은 없다 (API 만)
- API
  - `POST /api/uploads/mapping-suggestion` (ADMIN, multipart `type`, `file`) → `CsvMappingSuggestion`
    (`standard`, `aiUsed`, `mapping`, `missing`, `warnings`, `fileHeader`, `standardHeader`)
  - `POST /api/uploads` 에 `mapping` (JSON, 선택)

```bash
# 1) 제안 받기
curl -u admin:비밀번호 -F type=PAYMENT -F file=@pg.csv localhost:8080/api/uploads/mapping-suggestion
# 2) 확인한 매핑으로 업로드
curl -u admin:비밀번호 -F type=PAYMENT -F file=@pg.csv   -F 'mapping={"payment_id":"거래ID","merchant_uid":"주문번호","amount":"금액","status":"상태","paid_at":"결제일시"}'   localhost:8080/api/uploads
```

## 4. 테스트

| 대상 | 방법 |
|---|---|
| 기능 로직 | `AiClient` 를 Mockito 로 바꾸고 H2 로 실행. 네트워크 없음 |
| Ollama 클라이언트 | 테스트 안에서 띄운 가짜 Ollama HTTP 서버로 요청 모양·응답 처리·오류를 확인 (`OllamaAiClientTests`) |
| 꺼짐 상태 | 기본 설정(꺼짐)으로 기존 테스트가 전부 통과하는지 |
| 실제 호출 | 자동 테스트에 넣지 않는다. Ollama 를 띄우거나 키를 넣고 화면에서 수동 확인 |
