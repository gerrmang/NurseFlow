# B10b-2 웹 확정 전 점검·항목별 확인·확정 검증

2026-11-30, Claude. 브랜치 `feat/web-draft-confirm`, 기준 dev `d8d1cff`(#77 B10b-1 병합 포함).

## 범위

- 초안 화면(`/wards/:wardId/draft-roster`)에 확정 전 점검 영역을 붙였다. 화면은 지금 불러온 초안 revision(ETag) 기준으로 아래를 읽고, 편집·자동배치 결과·충돌 재조회로 ETag가 바뀌면 다시 읽는다.
  - 초안이 없을 때: `GET /wards/{wardId}/setup-readiness`의 설정 준비 상태(설정됨이 아닌 항목만, 필수 누락을 먼저).
  - 초안이 있을 때: `GET /rosters/{id}/generation-precheck`의 항목과 팀·근무 종류별 선임 부족 예상(사유·필요/가능 근무일·처음 부족한 날), `GET /rosters/{id}/night-diagnostics`의 전담 인원 충족 여부와 SOF 누락·초과, 전담 최소 Night 부족, 전담 기록 문제. 둘 다 안내용이며 확정을 막지 않는다.
  - `GET /rosters/{id}/confirmation-check`의 필수 규칙 위반, 일반 미충원, 선임 미충원, 목표시간 미달(간호사별 목표·환산·부족 시간).
- 항목마다 체크박스와 분류별 "모두 확인"을 둔다. 필수 규칙 위반이 없고(`confirmable`) 서버가 준 항목을 모두 체크해야 "확정하고 공개"가 켜지고, 한 번 더 확인한 뒤 `POST /rosters/{id}/confirm`을 보낸다. 본문은 서버가 준 항목 그대로(`generalUnfilledSlotIds`, `seniorUnfilledSlotIds`, `hourShortfalls[{nurseId, shortfallMinutes}]`), 헤더는 불러온 If-Match와 Idempotency-Key다. 최종 판정은 서버가 한다.
- 오류 처리:
  - 409 `CONFIRM_ACK_MISMATCH`: 확인 항목을 다시 읽고 체크를 모두 지운 뒤 다시 확인하게 한다.
  - 422 `UNFILLED_ACK_REQUIRED`·`HOUR_SHORTFALL_ACK_REQUIRED`·`RULE_VIOLATION`: 확인 항목을 다시 읽고 서버 사유를 보여 준다. `ROSTER_REQUIREMENTS_REQUIRED`는 안내만 한다.
  - 412 `STALE_ROSTER_REVISION`, 409 `NOT_DRAFT`: B10b-1 편집과 같은 충돌 처리(최신 초안 재조회, 재전송 없음, "최신 근무표를 확인했어요" 전까지 편집 잠금).
  - 네트워크·5xx·비정상 응답: 이미 공개됐을 수 있어 편집·월 이동을 잠그고 "같은 확정 요청으로 확인"을 보여 준다. 이 버튼은 같은 키·If-Match·본문을 다시 보내 서버가 처음 결과를 돌려주게 한다(두 번 공개되지 않음). "최신 근무표를 확인했어요"로는 잠금이 풀리지 않는다.
- 확정 직후: 초안 목록을 다시 읽고(이 달은 초안 없음·공개본 있음이 된다) "확정 결과" 카드에 공개 revision과 `공개 근무표 보기` 링크를 보여 준다.

## 자동 검사 (클라우드 환경, `web/`)

| 명령 | 결과 |
| --- | --- |
| `npm run api:check` | OpenAPI 생성 타입 일치 |
| `npm run typecheck` | 성공 |
| `npm run lint` | 성공 |
| `npx vitest run` | 38파일 중 31파일 통과·7파일 opt-in 건너뜀. 599개 통과·7개 건너뜀·실패 0 |
| `npm run build` | 성공 |

- 신규: Store 11개(`src/draft/DraftReviewStore.test.ts`), 화면 5개(`src/pages/DraftReviewPanel.test.tsx`). 메모리 서버 fixture `src/test/draftFixtures.ts`에 준비 상태·생성 전 점검·Night 진단·확인 항목·확정(키 재생 포함)을 가상 간호사로만 추가했다.
- 확인한 사례: 세 영역 로드, 항목을 모두 체크해야만 확정 가능, 확정 요청 본문·If-Match·키, 확정 후 공개 결과와 초안 없음 상태, 필수 위반 시 버튼 비활성·요청 없음, 목표시간이 바뀐 뒤의 `CONFIRM_ACK_MISMATCH`, 확정 시점의 `RULE_VIOLATION`, 412 충돌 위임, 결과 불명확(서버는 공개했지만 응답 유실) 후 같은 요청 재전송으로 복구, 초안이 바뀐 뒤 여전히 남은 항목의 체크 유지, 초안이 없을 때 준비 상태, 확인 항목을 못 읽으면 확정 불가.

## 실행하지 못한 검사

- 실서버 연동: B10b-1과 같은 이유(이 클라우드 환경에서 Gradle 의존성 다운로드가 막혀 backend bootJar를 만들지 못함)로 실제 Spring 서버와의 확정 흐름은 확인하지 못했다. 로컬에서 bootJar를 만든 뒤 초안 생성→자동배치→확인 항목 체크→확정→공개 달력 조회를 직접 확인해야 한다.
- 실제 브라우저 화면 확인, 실제 Kakao 로그인, Android(B10a)는 하지 않았다.

## 알려진 제한

- 확인 항목·Night 진단·준비 상태는 ETag가 없어 정책·목표시간만 바뀐 경우 화면이 자동으로 다시 읽지 않는다. 새로고침하거나 확정 시 `CONFIRM_ACK_MISMATCH`를 받으면 다시 읽는다.
- Night 진단의 SOF 누락은 안내만 하며, SOF 휴식일 입력 화면은 이 PR 범위가 아니다.

## API·DB·배포

- API·DB·환경변수·의존성 변경 없음. 웹 정적 빌드만 바뀐다. 되돌리기는 이 PR의 스쿼시 커밋 revert.

## 리뷰 반영 (기준 `a660247`)

- [P2] 확정 응답 유실 뒤 새로고침하면 복구 버튼이 사라짐: "같은 확정 요청으로 확인" 카드를 초안 조회 결과와 무관하게 페이지 상단에 표시한다. 이미 공개돼 초안이 사라져도 버튼이 남고, 누르면 처음 결과(공개 revision)를 돌려받아 잠금이 풀린다.
- [P2] 새 revision의 확인 항목을 불러오는 중에 이전 체크로 확정 가능: 확인 항목 조회를 시작할 때 이전 항목을 즉시 비우고, 조회 중이거나 응답의 `revision`이 화면의 초안 revision과 다르면 확정을 막는다(`confirm`에 revision 인자 추가). 다르면 새로고침 안내를 보여 준다.
- 회귀 테스트 3개(Store 2, 화면 1)를 추가했고, 수정 전 코드에서 3개 모두 실패하고 수정 후 통과함을 확인했다.
- [P3] 확인 항목 조회 실패가 새로고침으로 복구되지 않음: "새로고침"이 초안을 다시 읽은 뒤 같은 revision이어도 확인 항목·점검·Night 진단을 다시 조회한다(초안이 없으면 준비 상태).
- [P3] `공개 근무표 보기`가 확정한 달을 열지 않음: 링크에 `?month=YYYY-MM`을 붙이고 공개 근무표 화면이 이 값을 첫 대상 월로 쓴다(형식이 틀리면 이번 달).
- P3 회귀 테스트 2개(새로고침 재조회, 월 파라미터)를 추가하고 링크 기대값을 바꿨다. 수정 전 코드에서 3개 실패, 수정 후 통과를 확인했다.
