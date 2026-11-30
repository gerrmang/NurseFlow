# B7c 웹 Night 정책·전담 기간 설정 검증

2026-11-30, Claude. 브랜치 `feat/web-night-settings`, 기준 dev `d8d1cff`.

## 범위

- 관리자 화면 `/wards/:wardId/night-settings`. 근무 설정 화면과 휴일·목표시간 화면에서 링크한다. 관리자가 아니면 보호된 설정을 읽기 전에 거부한다.
- Night 정책(`GET`/`PUT /wards/{wardId}/night-policy`): SOF 기준 Night 횟수(1~31), SOF 일수(0~31, 0이면 진단 끔), 전담 인원(0~50), 순환 개월 수(1~12), 전담자 월 최소 Night(0~31). 범위를 벗어나거나 비어 있으면 저장 버튼이 꺼진다. 저장은 병동 정책 ETag를 If-Match로 보낸다.
  - 412 `STALE_POLICY_REVISION`: 저장하지 않았다고 알리고, 최신 정책을 다시 읽어 입력은 그대로 두고 값이 다른 칸에 최신 저장값을 함께 보여 준다. 자동 재전송은 없고, 관리자가 다시 저장하면 새 ETag로 보낸다.
  - 네트워크·5xx·비정상 응답: 결과 불명확으로 저장을 잠그고 "최신 설정 조회"로 확인하게 한다.
- 전담 기간(`GET`/`POST /wards/{wardId}/night-dedicated-terms`, `POST .../{termId}/end`):
  - 편성 대상 간호사만 고를 수 있다. 시작 월(기본 다음 달)과 선택 종료 월. 종료 월을 비우면 순환 개월 수만큼이라는 안내를 보여 준다.
  - 간호사별로 묶어 기간·상태(진행·예정, 조기 종료, 시작 전 취소)·처음 계획한 종료 월을 보여 준다. 끝나지 않은 기간은 "조기 종료"(시작 월~현재 종료 월 사이에서 마지막 월 선택), 아직 시작하지 않은 기간은 "시작 전 취소"(시작 월의 전월로 종료).
  - 오류: 409 `NIGHT_DEDICATED_TERM_OVERLAP`, 400 `INVALID_NIGHT_DEDICATED_TERM`·`INVALID_MONTH`, 404 `NURSE_NOT_FOUND`·`NIGHT_DEDICATED_TERM_NOT_FOUND`를 각각 안내한다. 결과 불명확이면 목록을 다시 읽는다. 서버가 같은 요청에 기존 기록을 돌려주므로 다시 보내도 중복되지 않는다.
  - "시작 전 취소한 기록도 보기"로 `includeCancelled=true` 목록을 본다.
- 이 설정은 배치·필수 규칙과 초안 revision을 바꾸지 않으며, 초안 화면의 Night 진단에만 반영된다고 화면에 적었다.

## 자동 검사 (클라우드 환경, `web/`)

| 명령 | 결과 |
| --- | --- |
| `npm run api:check` | OpenAPI 생성 타입 일치 |
| `npm run typecheck` | 성공 |
| `npm run lint` | 성공 |
| `npx vitest run` | 38파일 중 31파일 통과·7파일 opt-in 건너뜀. 599개 통과·7개 건너뜀·실패 0 |
| `npm run build` | 성공 |
| `git diff --check` | 성공 |

- 신규: Store 10개(`src/night/NightSettingsStore.test.ts`), 화면 6개(`src/pages/NightSettingsPage.test.tsx`). 가상 간호사만 쓰는 메모리 서버 `src/test/nightFixtures.ts`(정책 ETag·412, 겹침, 같은 요청 재생, 조기 종료·취소).
- 확인한 사례: 비관리자 거부, If-Match 저장과 새 ETag, 잘못된 입력 미전송, 412 뒤 입력 유지·최신값 표시·재전송 없음·명시적 재저장, 결과 불명확 잠금과 조회 뒤 해제, 순환 기본 길이로 지정, 겹침 오류, 응답 유실 뒤 목록 재조회와 같은 요청 재전송의 중복 없음, 조기 종료·시작 전 취소·취소 기록 보기, 종료 월 연장 거부, 설정 화면 링크.

## 실행하지 못한 검사

- 실서버 연동: 이 클라우드 환경에서 Gradle 의존성 다운로드가 막혀 backend bootJar를 만들지 못해 실제 Spring 서버와는 확인하지 못했다. 로컬에서 정책 저장·두 탭 412·전담 지정·겹침·조기 종료 뒤 초안 Night 진단 반영을 확인해야 한다.
- 실제 브라우저 화면 확인, 실제 Kakao 로그인.

## 알려진 제한

- 전담 기록의 간호사 이름은 `roster-eligibility` 목록에서 찾는다. 목록에 없는(병동을 떠난) 간호사의 기록은 "목록에 없는 간호사"로 보인다.
- 근무 형태가 Night 전담인데 기간이 없는 간호사 안내는 초안 화면의 Night 진단(B10b-2)에서 보여 준다.

## API·DB·배포

- API·DB·환경변수·의존성 변경 없음. 웹 정적 빌드만 바뀐다. 되돌리기는 이 PR의 스쿼시 커밋 revert.
