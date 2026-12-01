# Figma 후속 수정 실행 검증 · 2026-12-01

## 판정과 범위

`fix/figma-design-audit`의 등록→초대 연결, 팀 간 이동, 진단 탐색을 브라우저와 읽기 전용 Android 에뮬레이터에서 확인했다. 실행 중 발견한 데스크톱 배치·탭 정렬·변경 이력 제목·Android 가변 글꼴과 표면 색을 수정했다. 아래 검사 통과를 **전체 Figma 문서의 모든 화면·상태가 픽셀 단위로 일치한다는 판정으로 확대하지 않는다.** 기존 조사 보고서 §6의 남은 항목과 계약 의존 항목은 별도로 유지한다.

기준은 [최신 Figma](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=7-221), 웹 L5W-2 `195:8012`(1440×900), 구성원 J8 `158:6710`과 순서 편집 L6-2 `197:9211`(각 360×800)이다. 웹은 **1440×900을 주 검증**, 1024×768을 보조 검증으로 사용했다. 최초 360×800 검사는 모바일 공통 요소/반응형 보조 검사이며 데스크톱 검사로 세지 않는다.

## 실행 환경과 데이터

- 웹: 실제 Vite 앱 `localhost:5174`, Spring Boot `127.0.0.1:18091`, 메모리 H2, 저장소의 가상 OIDC 공급자 `127.0.0.1:18090`. 실제 Kakao 인증은 아니다. 토큰·인증 코드는 메모리에서만 사용하며 검증 기록에 저장하지 않았다.
- Android: Pixel_10, Android 17/API 37.2, `emulator-18082`, 1080×2424, 420dpi(약 411dp 폭). `-read-only -no-window -no-audio -no-snapshot-save`로 실행했다. 기본 ADB 포트는 Windows 예약 범위와 충돌해 빈 콘솔/ADB 포트 18082/18083을 썼다. AVD 원본·전역 프록시·보안 설정은 바꾸지 않았다.
- 기기 검사는 `IsolatedSessionTestRunner`, 가상 API 또는 MockWebServer를 사용한다. 실제 MainActivity 탐색·회전 검사와 Compose 화면 검사를 구분한다. Android의 실제 Spring 연결/실제 Kakao 검증으로 표시하지 않는다.
- 모든 화면의 사람·병동·기록은 가상 데이터다. 기존 사용자 `nurseflow.mv.db`, `nurseflow.trace.db`, 비밀 설정은 읽거나 수정하지 않았다.

## 발견해서 수정한 내용

| 문제 | 수정·확인 |
| --- | --- |
| 구성원 탭의 링크와 버튼이 서로 다른 폭/높이로 표시됨 | 공통 segmented 스타일에 링크·현재 항목을 포함했다. 1440px에서 세 탭 높이 36px, 너비 약 330.67px로 같음을 DOM 좌표로 확인했다. |
| 근무 형태 변경 이력의 제목이 비어 있음 | 실제 서버가 반환하는 `WORK_PATTERN`을 로컬 소비 타입과 제목에 추가하고 웹의 GENERAL/DE/N 표시를 번역했다. 서버/OpenAPI는 수정하지 않았다. 이 enum이 OpenAPI에 빠져 있는 계약 차이는 남는다. |
| 웹 초안의 큰 요약/생성 카드 때문에 격자가 첫 화면 아래로 밀림 | 데스크톱 월·버전·생성 도구 막대와 작은 요약으로 줄였다. 진단을 격자 오른쪽 320px 패널로 옮기고 조회용 진단과 확정 항목 확인을 구분했다. 후보 선택 시 같은 패널에서 배치한다. |
| 날짜 셀이 내용의 최소 크기 때문에 늘어나고 빈 날짜가 큰 초록색 + 버튼으로 보임 | 이름 140px·날짜 30px·환산 64px로 고정하고 실제 월 길이에 따라 테이블 폭을 계산한다. 빈 날짜는 중립 표면으로 두고 포커스/hover 시 +를 보인다. 미충원 팀 이름의 세로 줄바꿈을 없애고 접근 가능한 이름은 유지했다. 주말 색을 적용했다. |
| Android 본문이 지나치게 가늘게 표시됨 | 동봉 가변 글꼴의 `wght` 기본값이 **100**임을 폰트 테이블에서 확인했다. Compose에 400/500/600/700 축을 명시했다. 수정 APK의 실제 캡처에서 확인했다. |
| Android 카드/대화상자에 기본 연보라색이 남음 | Material surface container 계열을 NurseFlow 흰색 표면에 연결했다. 최신 앱 캡처의 캔버스 픽셀 `#F4F6F8`, 카드 픽셀 `#FFFFFF`를 확인했다. |
| Android 구성원 목록에 긴 안내와 순서 편집 도구가 항상 섞여 있음 | 작은 병동/인원 부제·탭·팀별 이름/선임/미가입 행·48dp 하단 등록 버튼으로 정리했다. 순서 편집을 누르거나 팀 간 이동 모드를 켜면 편집 도구를 연다. 편집 순서는 회전 후 유지되며 명시 저장 전에는 서버에 쓰지 않는다. |

## 화면·동작 결과

| 항목 | 실제 확인한 결과 |
| --- | --- |
| 웹 등록→초대 | 팀/형태/선임을 순차 저장한 후 생성 응답 ID가 선택된 초대 입력으로 이동했다. 새 환경의 데스크톱 N 전담 등록도 확인했다. 초대 목록은 0건으로 유지되며 별도 발급 버튼을 누르기 전에는 링크를 발급하지 않는다. |
| 웹 등록 부분 실패 | 장시간 사용한 검증 서버가 500을 반환했을 때 기존 생성 ID·중단 단계·미확인 잠금을 유지하고 초대 이동과 중복 등록을 막았다. |
| 웹 진단 탐색 | 실제 Spring 응답의 일반/선임 미충원에서 현재 칸과 후보로 이동했다. 목표 미달 간호사를 누르면 해당 시간 필터가 열리고, 전체 보기 후에도 시간 탭을 유지한다. |
| 웹 1440×900 배치 | 전체 document 폭 1440px로 페이지 가로 넘침 없음. 격자 가시 폭 **816px**, 오른쪽 패널 **320px**, 패널 x=1096px로 기준과 같다. 격자 y=183px(기준 185px), 패널 y=182px(기준 185px). 이름과 데이터 행 수는 가상 서버 데이터이므로 Figma 예시 내용으로 채우지 않았다. |
| 웹 1024×768 | document 폭 1009px(세로 스크롤바 제외), 페이지 전체 가로 넘침 없음. 긴 격자·시간표는 해당 영역 안에서 스크롤한다. |
| Android 팀 내부 순서 | 실제 길게 누르기/드래그와 위아래 버튼으로 로컬 순서를 바꾼 뒤 명시 저장·최신 목록을 확인했다. |
| Android 팀 간 이동 | 실제 long press→다른 팀 카드 drop→확인 대화상자 순서를 실행했다. 확인 전 팀 API 쓰기 0회, 확인 뒤 대상 t2로 1회 저장됨을 검증했다. |
| Android 루트/회전 | MainActivity의 구성원 탭 진입, 순서 편집, 팀 추가 입력 중 Activity 재생성, 입력/미저장 순서 유지와 쓰기 0회를 확인했다. |

숫자·날짜·인원·근무·휴식·확정 허용 여부는 서버 응답을 사용한다. 시각 검증을 맞추려고 근무나 실제 서버 진단을 가짜로 채우지 않았다.

## 자동 검사

- 웹: `npm --prefix web run api:check`, `typecheck`, `lint`, `test -- --run`, `build` 성공. 마지막 전체 회귀는 **647개 중 639 통과·opt-in 8 건너뜀·실패 0**, opt-in 서버 검사는 별도 실행했다. JS 약 601kB 청크 경고와 동봉 Noto Sans KR 약 10.4MB는 유지된다.
- 가상 인증 + 실제 Spring/H2 인수: B4b/B5b/B7b/B8b/B9b/B10b/holiday 환경변수를 켜고 7개 `*.server.test.ts`를 `--maxWorkers=1`로 실행해 **8개 통과, 실패/건너뜀 0, 20.58초**. 새 B5b 검사는 초안이 이미 있는 병동에서 N 전담을 기록→근무 형태→선임 순으로 등록하고 중복이 없는지 확인한다.
- Android JDK 21: `:app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug --offline --no-daemon` **성공(1분 49초)**. 단위 XML 328개 중 **324 통과·4 opt-in 건너뜀·실패/오류 0**, Lint **오류 0·경고 26**.
- Android 최신 APK 직접 계측: StaffAdminScreenUiTest 5 + StaffAdminNavigationDeviceTest 1 + HolidaySettingsScreenUiTest 3 + HolidaySettingsRotationTest 1 + ScheduleSettingsScreenUiTest 5 + OffRequestScreenUiTest 7 = **22개 전부 통과, 실패/건너뜀 0, 68.32초**. 앱과 테스트 APK를 명시 설치하고 `adb -s emulator-18082 shell am instrument -w -r -e class ... com.nurseflow.app.test/com.nurseflow.app.test.IsolatedSessionTestRunner`로 실행했다.
- `git diff --check` 성공. CRLF 변환 안내는 공백 오류가 아니다.

첫 기기 실행의 실패 2개는 테스트 fixture의 새 달력 조회를 쓰기로 세던 처리와 이전 부재 드롭다운 탐색이었다. 실제 읽기 응답/새 시트 진입으로 고친 후 위 22개가 통과했다. 희망 오프 실서버 검사는 기본 조회 월이 다음 달인 계약에 맞게 테스트 초기 월을 보정했다. 기존 검증을 삭제하거나 실패 조건을 완화하지 않았다.

## 확인하지 못했거나 남아 있는 범위

- USB 실기기는 연결되지 않았고 사용자가 에뮬레이터 우선 검증을 선택했다. 물리 기기·실제 Kakao·원격 CI·배포는 미검증이다.
- 웹 팀 간 drag/drop은 실제 브라우저 마우스 제스처로 완료하지 못했다. DOM 전용 탭은 native drag를 지원하지 않고, 별도 Whale 창 연결은 창 소유자 식별 오류로 실패했다. 확인 전 무쓰기/대상 ID 보존을 검사하는 컴포넌트 테스트는 통과했다. Android 실제 터치 드래그 통과와 구분한다.
- 장시간 열린 검증 DB에서는 등록 근무 형태 500, 구성원 비활성화 시 H2 check constraint 오류, 반복 병동 생성 한도 도달을 관찰했다. 새 메모리 서버를 시작한 직후 묶어서 실행한 인수 8개 및 데스크톱 N 전담 등록은 통과했다. **장시간 가동 중 오류의 근본 원인을 고쳤다고 주장하지 않는다.** 서버 소스 수정은 없으며 운영 환경 재현 여부는 별도 서버 조사 대상이다.
- 전체 44개 정적 차이의 시각 인수를 모두 끝낸 것은 아니다. 특히 데스크톱 설정 사이드 탭, 세부 요약 칩/필터·진단 시간/경력분포 탭, 나머지 정책/상세 시트·공통 상태의 세부 구성과 기존 C01~C07 계약 차이는 [조사 보고서 §6](figma-design-audit-2026-11-30.md#6-구현-진행-2026-12-01)을 계속 따른다. 이번 캡처는 전체 이미지의 무차이율/SSIM 결과가 아니다.

## 증거

모두 로컬의 가상 데이터 화면이다. Android 원본은 시스템 바를 포함한다. 360px 디자인과 에뮬레이터의 물리 픽셀을 같은 단위로 간주하지 않는다.

- [Figma 웹 기준](verification/figma-final-2026-12-01/figma-draft-1440.png), [웹 초안 1440](verification/figma-final-2026-12-01/web-draft-1440.jpg), [웹 시간 진단 1440](verification/figma-final-2026-12-01/web-diagnosis-1440.jpg), [웹 1024](verification/figma-final-2026-12-01/web-draft-1024.jpg)
- [웹 구성원 탭](verification/figma-final-2026-12-01/web-staff-1440.jpg), [데스크톱 등록→초대 대상](verification/figma-final-2026-12-01/web-register-invite-1440.jpg)
- [Figma 구성원](verification/figma-final-2026-12-01/figma-staff.png), [Android 실제 루트 목록](verification/figma-final-2026-12-01/android-staff-root.png), [팀 간 드래그 확인](verification/figma-final-2026-12-01/android-staff-transfer.png)

## 변경/배포/되돌리기와 공유 인계

서버·OpenAPI·DB 스키마·배포 환경 변경 없음. 클라이언트 수정과 테스트/검증 기록만 추가했다. 서버 필수 규칙은 유지한다. 클라이언트 배포 시 새 웹 번들과 APK가 필요하며 데이터 이전은 없다. 이번 작업 파일의 diff만 되돌리면 체크포인트 `e2938cf63d1cbd8dbe4b646b5535c6bdc52f8340` 클라이언트로 복원할 수 있다. 사용자 DB/trace를 롤백 대상에 포함하지 않는다.

같은 공유 worktree와 `fix/figma-design-audit`에서 이어 간다. 이 보고서 작성 시점에는 후속 수정/검증이 미커밋 상태였고 최초 1~6차 체크포인트만 푸시돼 있었다. 이후 사용자 커밋·푸시 요청과 공유 인계는 [최신 작업 현황](work-status.md)을 우선한다. PR·병합·배포는 하지 않았다.
