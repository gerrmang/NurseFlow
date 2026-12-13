# Android 최신 디자인·동작 시연 검증

2026-12-05(KST), PR #125의 기존 `codex/cross-client-e2e`에서 최신 dev `21e5d84b`(#119~#124 포함)를 통합해 실제 MainActivity 시연을 다시 실행했다. 아래 검사는 앱 내부 가상 병동이며, 실제 서버 교차 클라이언트 검사는 [B12 기록](b12-verification-2026-12-05.md)과 구분한다.

## 최종 결과

최종 실행 종료0, MainActivity 기기 검사2건 통과·실패0, 계측 시간47.803초. [결과 JSON](verification/android-redesign/result.json), [계측 출력](verification/android-redesign/instrumentation.txt), [MP4 영상](verification/android-redesign/android-redesign.mp4)을 갱신했다. 주요 지점 PNG23개와 이전 실패 캡처를 보존했다. MP4는6,060,638바이트다.

| 범위 | 실제 실행한 동작 | 결과 |
| --- | --- | --- |
| 로그인·홈·역할 메뉴 | 관리자/간호사 진입, 병동 선택·회전·로그아웃, 간호사 관리자 메뉴 비노출 | 통과 |
| 구성원·초대 | 목록·상세·뒤로, 초대 목록·새로고침 | 통과 |
| 근무 유형·수요 표 | D 유형 조회, 실제 다음 달 초안으로 월 조회, 팀별 매일 인원 표 표시 | 통과 |
| 근무 규칙·Night | 현재 연속근무 상한을 읽어 변경 → 저장 버튼 → 확인 → 최신 요약 확인 | 통과 |
| 초안·그리드 | 다음 달 초안, 간호사×날짜 표·실제 행 표시, 날짜별 보기로 복귀 | 통과 |
| 대상 월 전달 | 시연 API로 수요를 비운 뒤 설정 진입, 대상 월과 회전 후 유지 | 통과 |
| 공개표·희망 오프 | 본인/병동 공개표의 실제 달력 로딩 완료, 희망 오프 제출·회전·재진입 조회 | 통과 |

규칙 변경과 희망 오프는 앱의 시연 backend 메모리에 반영된다. 프로세스 종료 뒤 유지되는 저장은 아니다. 수요 표의 값 저장, 그리드 개별 배정·OF 일괄 채우기의 전체 동작을 이 시연만으로 검증했다고 주장하지 않는다. 해당 동작의 서버·클라이언트 회귀는 dev 통합 검증과 B12의 실제 서버 시나리오를 참고한다.

## 이번 검사 보완과 실패 처리

- 캡처를 열어 기존 병동 공개표가 로딩 화면을 찍는 것을 확인했다. 실제 날짜 접근성 노드가 나타날 때까지 기다린 뒤 촬영하도록 보완했고 최종 캡처에서 달력을 확인했다.
- 최근 기능을 확장한 첫 실행은1통과·1실패였다. 규칙 저장 후 확인창 대기가 시간 초과됐고 [실패 캡처](verification/android-redesign/before-fix-rules-keyboard.png)에 숫자 키보드가 열린 상태로 저장 버튼이 가려져 있었다.
- 테스트에서 키보드를 닫고 버튼을 스크롤해 실제 표시 상태를 단언한 뒤 클릭하도록 수정했다. 수정 후 재실행이 통과했다. 이후 규칙 요약·그리드 행도 화면 안에 들어오도록 캡처 위치를 보완하고 최종2건을 다시 통과했다. 제품 코드는 변경하지 않았다.
- 기존 초대 관리 staff 기본 쿼리 별칭 복구와 알 수 없는 요청 거부 회귀는 유지했다. [이전 초대 실패](verification/android-redesign/before-fix-invitations.png)는 과거 검증 자료다.

## 시연 자료와 재현

- 최신 추가 화면: [팀별 수요](verification/android-redesign/07b-team-demand.png), [규칙 저장 후 요약](verification/android-redesign/07c-rules-saved.png), [그리드](verification/android-redesign/09a-roster-grid.png)
- [로그인](verification/android-redesign/00-login.png), [관리자 홈](verification/android-redesign/01-admin-home.png), [구성원](verification/android-redesign/03-members.png), [초대](verification/android-redesign/06-invitations.png), [휴일](verification/android-redesign/08-holidays.png)
- [초안](verification/android-redesign/09-draft-review.png), [대상 월](verification/android-redesign/11-carried-month.png), [본인 근무](verification/android-redesign/13-personal-roster.png), [병동 전체](verification/android-redesign/14-ward-roster.png), [희망 오프 결과](verification/android-redesign/17-request-saved.png)

JDK21·Android SDK35·부팅된 전용 에뮬레이터가 필요하다. 사용자 세션이 있는 기기에서는 실행하지 않는다.

```powershell
cd android
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug --offline --no-daemon
cd ..
node scripts/e2e/android-redesign-demo.mjs --serial emulator-18082 --adb C:/Users/jjang/AppData/Local/Android/Sdk/platform-tools/adb.exe
```

실행기는 명시적 opt-in `androidRedesignE2e=true`를 전달하고 `OK (2 tests)`와 실패 표기를 검사한다. 자료의 thisMonth/nextMonth와 기기 월을 대조하고 오래된 자료는 갱신을 요구한다. 일반 기기 검사에서는 고정 자료 시연을 건너뛴다. 상태 표시줄 시각은 에뮬레이터 설정을 따른다.

## 검증 한계와 인계

Android419건 중415통과·기존 opt-in4건너뜀, 앱/계측 APK/Lint 성공. 시연 테스트 변경 후 해당 APK/Lint와 위 실제 기기 시연을 재실행했다. B12 실제 서버·웹·Android 결과와 전체 웹/백엔드 검사 수는 B12 문서를 따른다. 독립 정적 재리뷰에서 추가 결함은 없었으며 리뷰어는 기기 인수를 독립 재실행하지 않았다.

실제 Kakao·물리 기기·운영 DB·Figma 픽셀 비교·다양한 화면 크기/배율/다크 모드는 미검증이다. 이번 시연으로 실제 서버의 모든 관리자 설정 저장을 검증했다고 주장하지 않는다. 긴 진단 목록 뒤에 편집 영역이 놓이는 사용성 관찰은 남는다. 작업용 읽기 전용 에뮬레이터는 종료했다. API/DB/운영 설정 변경·병합·운영 배포는 없다. 복구는 추가 시연 검사와 검증 자료를 되돌리면 된다.
