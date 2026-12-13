# 9. 트러블슈팅

## 목록
| 번호 | 제목 | 분류 | 날짜 | 관련 이슈 |
|---|---|---|---|---|
| TS-001 | runbook 멱등성 검증에서 force 호출이 400(배치 ID 누락)으로 실패 | 테스트 | 2026-11-30 | #16 |
| TS-002 | 저장소를 옮긴 뒤 옛 워크트리의 미커밋 작업이 git 에 보이지 않음 | 설정 | 2026-12-12 | #83, #84 |
| TS-003 | 강제 재실행 때 처리하지 않은 건의 firstSeenJobId 가 새 Job 번호로 바뀜 | 데이터 | 2026-12-12 | #84 |
| TS-004 | PortOne 기간 필터 기본값이 상태 변경 시각 | 데이터 | 2026-12-13 | #85 |

분류: 성능 / 데이터 / 트랜잭션 / 설정 / 테스트 / 기타

---

## 작성 양식 (복사해서 사용)

### TS-000: <한 줄 제목>
- **날짜**: 
- **관련 이슈**: #
- **분류**: 

**증상**
<무엇이 어떻게 이상했나. 에러 메시지/로그>

**재현 방법**
1. 
2. 

**원인 분석**
<가설 → 확인 과정 → 진짜 원인>

**해결**
<무엇을 어떻게 바꿨나. 필요하면 코드 일부>

**검증**
<해결됐음을 어떻게 확인했나. 수치/테스트>

**배운 점 / 재발 방지**
- 

---

### TS-001: runbook 멱등성 검증에서 force 호출이 400(배치 ID 누락)으로 실패
- **날짜**: 2026-11-30
- **관련 이슈**: #16
- **분류**: 테스트

**증상**
- runbook 3-2의 `force=true` 호출이 HTTP 400으로 실패했다.
  - 응답: `{"code":"BAD_REQUEST","message":"paymentBatchId, orderBatchId 가 필요합니다"}`
  - job id와 valueDiff가 비어 있었다.
- 같은 블록의 반복 호출(1~3회)도 모두 400이었다.

**재현 방법**
1. runbook 3-2의 `$pb = (Invoke-Upload "PAYMENT" ...).id`, `$ob = (Invoke-Upload "ORDER" ...).id` 를 실행한다.
2. `"pb=[$pb]  ob=[$ob]"` 를 출력하면 둘 다 빈 값이다.
3. `Invoke-Job $pb $ob "EXACT" $true` 를 호출하면 400이 나온다.

**원인 분석**
- 가설 1: `force` 값 전달 방식 문제 → 에러 메시지가 `force`가 아니라 배치 ID 누락을 가리켜서 배제했다.
- 가설 2: 블록 앞부분(업로드 줄)을 실행하지 않았다 → 블록 전체를 실행해도 `$pb`, `$ob`가 여전히 비어 있어서 배제했다.
- 확인: 업로드 응답을 `ConvertTo-Json`으로 출력하니 `id`가 아니라 `batchId` 필드로 내려오고 있었다.
- 원인: runbook이 업로드 결과를 `.id`로 받고 있어 변수가 빈 값이 되었고, 요청에 배치 ID가 실리지 않아 서버 검증이 400을 반환했다. 서버 동작이 아니라 runbook의 필드 이름 불일치였다.

**해결**
- runbook의 업로드 결과 접근을 `.id` 에서 `.batchId` 로 수정했다.

```powershell
$pb = (Invoke-Upload "PAYMENT" "$ds/10k/payments.csv").batchId
$ob = (Invoke-Upload "ORDER"   "$ds/10k/orders.csv").batchId
```

**검증**
- 같은 요청 3회: 201 / 200 / 200, job 27 동일, valueDiff 300 동일, reused False/True/True
- force=true: 기존 job 27의 mismatch가 삭제되고 job 28이 800건으로 재생성되었다(valueDiff 300 동일).
- force 이후 일반 호출은 200, job 28 재사용(reused=True)이었다.

**배운 점 / 재발 방지**
- runbook에서 변수 대입 직후 `"pb=[$pb]  ob=[$ob]"` 로 값을 확인하는 단계를 둔다.
- API 응답 필드를 바꾸면 runbook의 접근 코드도 함께 수정한다.
- 400 응답은 `Body`를 먼저 출력해서 서버 메시지부터 확인한다.

---

### TS-002: 저장소를 옮긴 뒤 옛 워크트리의 미커밋 작업이 git 에 보이지 않음
- **날짜**: 2026-12-12
- **관련 이슈**: #83, #84
- **분류**: 설정

**증상**
- 작업 브랜치에는 커밋이 없는데 `.claude/worktrees/issue-NN` 폴더에는 파일이 있었고, 그 안에서 git 명령이 `not a git repository` 로 실패했다.

**원인 분석**
- 폴더의 `.git` 파일이 저장소를 옮기기 전 경로를 가리키고 있었다.

**해결**
- 임시 인덱스에 기준 커밋을 읽어 폴더와 비교해 패치를 뽑고, 새 워크트리에 최신 `main` 을 받은 뒤 3-way 로 적용했다. 미추적 파일은 따로 복사했다. 옛 폴더는 그대로 두었다.

```bash
export GIT_INDEX_FILE=<임시 파일>
git read-tree 70cfa29
git --work-tree=.claude/worktrees/issue-NN ls-files --others --exclude-standard
git --work-tree=.claude/worktrees/issue-NN diff --binary > wip.patch
unset GIT_INDEX_FILE
git worktree add -f .claude/worktrees/issue-NN-<이름> <브랜치>   # 이어서 main 병합, git apply --3way wip.patch
```

**배운 점 / 재발 방지**
- 작업 중이라도 커밋해 두면 저장소를 옮겨도 잃지 않는다.

---

### TS-003: 강제 재실행 때 firstSeenJobId 가 새 Job 번호로 바뀜
- **날짜**: 2026-12-12
- **관련 이슈**: #84
- **분류**: 데이터

**증상**
- `force=true` 재실행 뒤, 처리하지 않은 `OPEN` 불일치의 `firstSeenJobId` 가 새 Job 번호가 되었다.

**원인 분석**
- 비교 대상에서 대체된 Job 을 빼는 규칙을 처음 발견 Job 찾기에도 그대로 썼다. 처리한 건은 재실행 이어받기가 값을 복사해 가려져 있었다.

**해결**
- 처음 발견 Job 은 대체된 Job 까지 보고 찾도록 나눴다. 해소·이어받기 대상은 그대로 대체 Job 을 뺀다.

**검증**
- `CarryOverTests` 에 강제 재실행 테스트를 추가해 실패를 재현한 뒤 통과시켰다.

**배운 점 / 재발 방지**
- "비교 대상" 과 "이력의 출처" 는 조건이 다를 수 있으니 따로 확인한다.

---

### TS-004: PortOne 결제 목록의 기간 필터 기본값이 상태 변경 시각
- **날짜**: 2026-12-13
- **관련 이슈**: #85
- **분류**: 데이터

**증상**
- 배포 전 점검에서 발견했다. 기간만 지정하면 전날 결제가 다음 날 취소된 경우 전날 수집에서 빠져 거짓 `MISSING_IN_A` 가 생길 수 있었다.

**원인 분석**
- 공개 스펙(portone-io/server-sdk 의 openapi.json)상 `timestampType` 을 생략하면 `STATUS_CHANGED_AT` 이 적용된다. 정렬 기본값도 명시돼 있지 않아 페이지 사이에 순서가 흔들릴 수 있다.

**해결**
- `timestampType=CREATED_AT`, `sortBy=REQUESTED_AT`, `sortOrder=ASC` 를 명시했다.

**검증**
- 요청 내용을 확인하는 테스트를 추가했다. 실제 PortOne 호출은 확인하지 못했다.

**배운 점 / 재발 방지**
- 외부 API 의 생략 가능한 파라미터는 기본값을 확인하고 명시한다.
