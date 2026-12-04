# Android 디자인 수정 시연·동작 검사

2026-12-05(KST), #111~#114를 최초 `dev` `9b43d373`에서 검사한 뒤 최신 `origin/dev` `cc143b56`(#115~#118)을 통합해 실패를 수정·재검증했다. 같은 공유 worktree의 `codex/cross-client-e2e`에서 B12 검증과 함께 진행했다. 제품 변경은 Android 시연 읽기 응답의 기본 쿼리 별칭 처리로 한정한다.

## 결과

**최종 실제 MainActivity 기기 시나리오 2개 모두 통과(44.262초), 실행기 종료 코드 0.** 초대 목록 조회가 실패하던 이전 실행(1통과·1실패)을 수정하고 재실행한 결과다. 현재 JSON은 `passed=true`, failures=0이다.

| 범위 | 실행한 동작 | 결과 |
| --- | --- | --- |
| #111 로그인·홈·셸 | 로그인 화면 → 관리자/간호사 시연 계정 → 홈, 하단 탭 이동, 병동 바꾸기·선택, 홈 회전, 로그아웃 | 확인 |
| #111 권한별 메뉴 | 간호사에게 구성원 탭·초대 관리·근무 설정이 없는지 확인 | 통과 |
| #112 근무표 | 본인 근무·병동 전체 전환, 달력·근무 칩·다음 근무 표시 | 확인 |
| #112 희망 오프 | 다음 달 이동 → 28일 선택 → 확인창 → 제출 → 목록 확인 → 회전·탭 재진입 후 재조회 | 통과 |
| #113 관리자 검토 | 1월 초안의 월·단계·미충원 표시, 근무 칸 영역까지 스크롤 | 확인 |
| #113~114 월 전달 | 시연 fixture의 1월 수요를 비운 뒤 초안에서 `필요 인원 입력하기` → 설정의 대상 월 2027-01 → 회전 후 유지 | 통과 |
| #114 구성원 | 목록·간호사 상세의 머리말, 뒤로 이동 | 확인 |
| #114 초대 | 머리말·주 버튼·목록 로드·새로고침·뒤로 이동 | 수정 후 통과 |
| #114 설정·휴일 | 실제 Day 설정 폼 조회·선택, 휴일 달력·월 목표 조회, 머리말·뒤로 이동 | 확인 |

희망 오프 신청은 실제 앱의 시연 backend 메모리에 반영됐다. 앱 프로세스 종료 후에도 보존되는 저장은 아니다. 신청 화면의 선택 월은 회전 시 유지되며, 하단 탭에서 새로 진입할 때는 현재 월을 연다. 이 동작에 맞춰 재진입 후 1월로 이동해 제출한 신청이 남아 있는지 검사했다.

## 발견·수정: 초대 관리 시연에서 목록을 읽지 못함

- 수정 전 재현: 로그인 → `병동 관리자` → 더보기 → 초대 관리. `요청을 처리하지 못했어요.`와 `다시 시도`가 나오고, 새로고침 후에도 목록이 표시되지 않았다. [수정 전](verification/android-redesign/before-fix-invitations.png), [수정 후](verification/android-redesign/06-invitations.png).
- 코드·녹화 자료 대조: `InvitationAdminViewModel.reload()`는 초대 목록 뒤에 `InvitationApi.staff()`를 부른다. 이 API의 기본 인자 `includeInactive=false`는 `/staff?includeInactive=false`로 전송된다. 녹화 자료에는 `/staff`와 `/staff?includeInactive=true`만 있다. `DemoWorld`가 이 조회를 별도로 처리하지 않고, `DemoBackend`는 쿼리까지 일치하는 키가 없으면 `404 DEMO_NOT_RECORDED`를 반환한다.
- 영향은 이번에 **Android 시연 모드의 초대 목록**에서 확인했다. 실제 서버 초대 기능의 실패로 확대 해석하지 않는다.
- 수정: 정확한 녹화 키를 우선하고, `/wards/{id}/staff`의 단일 `includeInactive=false`만 같은 역할의 기본 staff 녹화로 연결한다. 추가 필터·잘못된 값·다른 경로는 404를 유지한다. 실제 `InvitationApi.staff()`를 쓰는 회귀는 수정 전 HTTP 404로 실패했고, 수정 후 통과했다. 기본 쿼리 별칭·알 수 없는 쿼리 거부 회귀도 추가했다.

## 사용성 관찰

관리자 1월 초안은 검토할 희망 오프 18건과 미충원 558칸 목록을 근무 칸 편집 영역 앞에 길게 펼친다. 아래 근무 칸까지 스크롤 이동은 가능했지만, 실제 편집 영역에 도달하려면 긴 목록을 지나야 했다. [하단 진입 캡처](verification/android-redesign/09b-draft-slots.png). 이는 기능 중단과 구분하는 사용성 관찰이며, 목록 접기나 요약 후 펼치기를 검토할 수 있다.

## 시연 자료

- [최종 46초 MP4](verification/android-redesign/android-redesign.mp4)
- [최종 기기 검사 원문](verification/android-redesign/instrumentation.txt), [집계 JSON](verification/android-redesign/result.json)
- 로그인·탐색: [로그인](verification/android-redesign/00-login.png), [관리자 홈](verification/android-redesign/01-admin-home.png), [병동 선택](verification/android-redesign/02-ward-list.png), [관리자 더보기](verification/android-redesign/05-admin-more.png)
- 관리자: [구성원](verification/android-redesign/03-members.png), [상세](verification/android-redesign/04-member-detail.png), [근무 설정](verification/android-redesign/07-schedule.png), [휴일](verification/android-redesign/08-holidays.png), [초안 검토](verification/android-redesign/09-draft-review.png), [빈 수요](verification/android-redesign/10-empty-demand.png), [대상 월 전달](verification/android-redesign/11-carried-month.png)
- 간호사: [홈](verification/android-redesign/12-nurse-home.png), [본인 근무표](verification/android-redesign/13-personal-roster.png), [병동 전체](verification/android-redesign/14-ward-roster.png), [희망 오프](verification/android-redesign/15-off-requests.png), [제출 확인](verification/android-redesign/16-request-confirmation.png), [신청 결과](verification/android-redesign/17-request-saved.png), [더보기](verification/android-redesign/18-nurse-more.png)

최종 주요 지점 PNG 20개와 수정 전 초대 오류 캡처를 저장했다. 녹화는 720×1600·45.819초·4,457,221바이트, PNG는 기기 원본 크기다. 가상 데이터만 사용한다. 상태 표시줄과 일시 표시는 에뮬레이터 설정을 따르며, 보고 날짜는 KST다.

## 재현 명령

JDK 21·Android SDK 35·전용 Pixel_10 에뮬레이터가 필요하다. 실제 서버·Kakao 키·계정은 필요하지 않다. 실기기나 사용자 세션이 있는 기기에 실행하지 않는다.

```powershell
cd android
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug --offline --no-daemon
cd ..
node scripts/e2e/android-redesign-demo.mjs --serial emulator-18082 --adb C:/Users/jjang/AppData/Local/Android/Sdk/platform-tools/adb.exe
```

실행기는 테스트 APK를 설치하고 명시적 `androidRedesignE2e=true`를 전달한 수동 instrumentation 뒤 캡처·MP4를 수집한다. 일반 기기 검사에서는 이 고정 녹화 자료 시연을 건너뛴다. 실행 시 녹화 자료의 thisMonth/nextMonth를 읽고 기기 현재 월과 일치하는지 검증하며, 자료가 오래됐으면 자료 갱신을 요구하는 명시적 실패를 낸다. `adb` 종료 코드만 보지 않고 JUnit `OK (2 tests)` 및 실패 표기를 검사한다. 정상적인 현재 실행은 종료 코드 0이다.

최신 dev의 초안 초기 월은 다음 달이다. 이에 맞춰 추가 월 이동을 제거했고, 실제 표시 이름과 동일한 버튼 문구를 가진 제목을 누르지 않도록 활성 클릭 노드만 선택한다. 지연 로딩 목록의 오프스크린 항목은 스크롤한 뒤 확인한다. 취소 시 원격 녹화·진행 중 테스트 앱·이번 실행 소유 프로세스를 정리한다.

## 검증 한계·인계

앱·계측 APK·Lint, Node 구문 검사, `git diff --check`를 통과했다. 최신 dev 통합 후 Android 단위 385개 중 381통과·기존 opt-in 4건너뜀·실패/오류 0. 서버 410개 중 405통과·opt-in 5건너뜀·실패/오류 0, bootJar 성공. 웹 api:check·typecheck·lint·build 성공. 전체 웹 검사는 `--maxWorkers=2 --testTimeout=15000`에서 749통과·opt-in 8건너뜀·실패 0이다(기본 5초에서는 첫 실행 6실패, worker2에서 1시간초과가 있어 제한 시간을 명시해 재검증했으며 테스트 기대값은 바꾸지 않았다).

독립 리뷰의 P3 3건(기존 adb reverse 보존, 날짜 의존 검사, 취소 정리)을 수정한 후 재검토에서 해소됐고 추가 P1~P3는 발견되지 않았다. `process-scope.test.mjs` 2개는 소유 자식 종료·다른 프로세스 보존, SIGINT handler의 비동기 정리 후 종료를 검증한다. 실제 OS Ctrl+C 전체 기기 흐름을 독립 재실행한 결과와 구분한다. 같은 검사를 Verify의 Demo seed checks 명령에도 추가했다. 독립 리뷰어는 전체 테스트·기기 검사를 재실행하거나 GitHub 승인을 제출하지 않았다.

Figma 원본과 픽셀 단위 대조, 다양한 화면 크기·글꼴 배율·다크 모드, 실제 Kakao·물리 기기·실서버 설정 저장·자동배치·공개는 검사하지 않았다. 이번 시연에서 API 응답을 임의로 성공으로 바꾸거나 새 UI를 대신 그리지 않았다. 빈 수요 상태 준비만 앱의 시연 API로 수행했다.

기존 B12 변경과 사용자 DB 파일을 보존했다. 같은 작업 브랜치에서 커밋·푸시·dev 대상 PR 게시를 진행하며 병합·배포는 하지 않는다. API·DB·운영 환경변수 변경 없음. 롤백은 시연 쿼리 별칭·추가 검사/도구/개발 의존성·검증 기록의 변경 복원이다. 실제 Kakao·물리 기기·운영 DB·실서버 쓰기 동작은 B12의 가상 인증 실연동과 구분한다.
