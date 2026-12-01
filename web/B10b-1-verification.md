# B10b-1 웹 초안 생성·편집 검증

2026-11-30, Claude. 브랜치 `feat/web-draft-generation`, 기준 dev `1799cf5`(#69 휴일·목표시간 병합 포함).

## 범위

- 관리자 화면 `/wards/:wardId/draft-roster`와 병동 목록의 `근무표 초안` 링크(관리자만).
- 월 선택, 초안이 없으면 만들기(`POST /wards/{wardId}/rosters`, Idempotency-Key). 같은 달 공개본이 있으면 수정 초안이라는 안내.
- 자동배치 시작(`POST /rosters/{id}/generation-jobs`, If-Match·Idempotency-Key, `preserveLockedAssignments` 선택)과 확인 단계, 진행률 폴링(`GET /generation-jobs/{jobId}`), 취소(`POST .../cancel`). 진행 중에는 편집·월 이동 잠금. 종료 상태별(COMPLETED·PARTIAL·TIMED_OUT·CANCELLED·FAILED) 안내와 결과 재조회. `SETUP_INCOMPLETE`·FAILED 진단은 서버 문구 그대로 표시.
- 초안 달력: 날짜별 근무 칸(코드·배치 간호사·미충원·선임 필수·고정). 칸 선택 시 편성 대상 간호사마다 `POST /rosters/{id}/assignments/validate`를 호출해 배치 가능/불가와 서버 사유(HARD)·참고(SOFT)를 보여 준다. 배치(PUT)·고정/고정 해제(같은 간호사 PUT `locked`)·배정 해제(DELETE).
- 충돌 처리: 412 `STALE_ROSTER_REVISION`, 409 `NOT_DRAFT`·`DRAFT_EXISTS`이면 최신 초안을 다시 불러오고 요청을 다시 보내지 않으며, 관리자가 "최신 근무표를 확인했어요"를 누르기 전까지 편집을 막는다. 네트워크·5xx·비정상 응답은 결과 불명확으로 잠그고 재조회한다.
- 제외(B10b-2): 준비 상태·생성 전 점검 화면, 미충원·선임·목표시간·Night 진단 목록, 항목별 확인 후 확정.

## 자동 검사 (클라우드 환경, Node 22.23.5, `web/`)

| 명령 | 결과 |
| --- | --- |
| `npm run api:check` | OpenAPI 생성 타입 일치 |
| `npm run typecheck` | 성공 |
| `npm run lint` | 성공 |
| `npx vitest run` | 36파일 중 29파일 통과·7파일 opt-in 건너뜀. 579개 통과·7개 건너뜀·실패 0 |
| `npm run build` | 성공 |
| `git diff --check` | 성공 |

- 신규: Store 11개(`src/draft/DraftRosterStore.test.ts`), 화면 6개(`src/pages/DraftRosterPage.test.tsx`), 실서버 opt-in 1개(`src/draft/DraftRosterStore.server.test.ts`). 가상 간호사만 쓰는 메모리 서버 fixture `src/test/draftFixtures.ts`.
- 확인한 사례: 초안 만들기와 키 전달, 자동배치 If-Match·본문·진행률·완료 후 재조회, 진행 중 편집 차단, 취소, 이미 끝난 작업의 취소(409) 후 결과 표시, `SETUP_INCOMPLETE` 진단 표시, 후보 사유 정렬과 비대상 간호사 제외, 배치→고정→해제의 ETag 갱신, 412 충돌 후 재전송 없음·확인 전 편집 차단·확인 후 최신 ETag로 재시도, `RULE_VIOLATION` 사유 표시, 503 결과 불명확 잠금, 비관리자 거부, 병동 목록 링크.

## 실행하지 못한 검사

- 실서버 연동: `NURSEFLOW_B10B_E2E=1 npx vitest run src/draft/DraftRosterStore.server.test.ts`는 backend bootJar가 필요하다. 이 클라우드 환경에서 Gradle의 Maven 저장소 다운로드가 응답 404로 막혀 JAR을 만들지 못해 실행하지 못했다(같은 파일을 curl로는 받을 수 있었다). 로컬에서 `backend/`의 bootJar를 만든 뒤 위 명령으로 실행해야 한다. 이 검사는 실제 Spring·가상 OIDC·메모리 H2로 초안 생성→필요 인원→자동배치→후보 사유→고정·해제→다른 탭 저장 뒤 412→재시도→고정 유지 재배치→간호사 403까지 확인한다.
- 실제 브라우저 화면 확인, 실제 Kakao 로그인, 여러 관리자 브라우저 동시 편집, Android(B10a)는 이번 범위에서 하지 않았다.

## 알려진 제한

- 서버에 초안별 진행 중 작업 조회 API가 없어, 새로고침하면 진행 중인 작업 ID를 잃는다. 그때 다시 시작하면 `GENERATION_ALREADY_RUNNING`(429) 안내가 나오고 끝난 뒤 새로고침하면 결과가 보인다.
- 후보 사유는 칸을 고를 때 편성 대상 간호사 수만큼 검증 요청을 보낸다(6개씩 묶음). 간호사가 많은 병동에서는 느릴 수 있어 서버에 칸별 후보 목록 API가 생기면 바꾼다.

## API·DB·배포

- API·DB·환경변수·의존성 변경 없음. 웹 정적 빌드만 바뀐다. 되돌리기는 이 PR의 스쿼시 커밋 revert.

## 리뷰 지적 수정 (2026-11-30, 기준 `1fb42cc`)

- [P2] 팀별 칸 구분: 병동 팀 목록(`GET /wards/{wardId}/teams`)을 함께 불러와 달력 칸·상세 패널·접근성 라벨에 팀명을 표시한다. 목록에 없는 팀은 `삭제된 팀`.
- [P2] 자동배치 시작 응답 유실: 시작 요청의 멱등 키·If-Match·본문을 `pendingStart`로 보관하고, 결과가 불명확하면 확인 버튼을 눌러도 편집을 잠근다. "같은 시작 요청으로 확인"이 같은 요청을 다시 보내 서버가 재생한 작업 ID를 회수한 뒤 진행 표시로 넘어간다. 412·422 같은 확정 거부면 보관을 지운다.
- [P3] 늦은 폴링 응답: 조회마다 번호를 매기고 취소 응답이 오면 앞선 조회를 무효로 한다. 같은 작업이 이미 종료 상태면 늦은 응답과 오류를 무시한다.
- 재현 테스트 3개(Store 2, 화면 1)를 먼저 추가해 수정 전 3개 실패를 확인했고 수정 후 통과했다. fixture는 서버처럼 같은 Idempotency-Key 시작 요청을 재생한다.
- [P2, 리뷰 6106367067] 취소 응답이 RUNNING이면 진행 중 조회가 무효화된 뒤 다음 조회가 예약되지 않아 화면이 잠겼다. 비종료 취소 응답 뒤 다시 조회를 예약한다. 재현 테스트를 먼저 추가해 실패(예약 0건)를 확인하고 수정 후 통과.
