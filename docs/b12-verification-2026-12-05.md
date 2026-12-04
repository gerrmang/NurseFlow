# B12 교차 클라이언트 E2E 검증

기준: 최초 `dev` `9b43d373`에서 구현한 뒤 `origin/dev` `cc143b56`을 통합했다. 작업 브랜치 `codex/cross-client-e2e`, 2026-12-05(KST).

## 재현 범위

한 명령으로 별도 Spring 서버·메모리 H2·가상 OIDC를 시작한다. 관리자 로그인, 병원 검색·병동 생성, 간호사 2명의 초대 발급·가입, 팀·경력·선임 설정, 초안·수요 입력, 서버 자동배치, 진단·명시 확인·공개까지 실제 API로 수행한다. 수동 순환 배치나 녹화 응답으로 자동배치를 대체하지 않는다.

| 시나리오 | 월·수요 | 서버 결과 | 클라이언트 대조 |
| --- | --- | --- | --- |
| 완전 충원 | 2027-01-09 Day 2칸 | 2배정, 미충원 0, COMPLETED | 웹·Android의 같은 월·공개 revision·본인 배정 날짜/코드/시작/종료 |
| 미충원 | 2027-02-09 Day 3칸 | 2배정, 미충원 1, PARTIAL | 같은 대조 + 병동 공개표의 미충원 1칸 |

각 달은 하루에 수요를 둔 작은 인수 fixture다. 한 달 전체의 충원율·성능·공정성을 평가한 결과로 해석하지 않는다.

확정 전 서버의 필수 규칙 위반 0건을 검사한다. 확인 없는 확정의 422 거부, 확인 목록을 제출한 확정, 같은 멱등 키 재요청의 결과 일치, 확인 기록 존재, 간호사의 초안 조회 403, 외부 계정의 공개표 조회 404도 확인한다. 목표시간 부족은 별도 항목으로 명시 확인한다.

웹은 실제 API 어댑터·PublishedRosterStore·React 페이지를 jsdom에서 검사한 뒤, Chromium에서 가상 외부 OIDC를 거치는 실제 웹 쿠키 로그인과 본인/병동 공개표·버전 기록을 확인한다. 데모 모드나 API 응답 가로채기를 사용하지 않는다.

Android는 같은 실행 중인 서버의 간호사 세션을 실제 refresh API로 복원한다. 실제 Retrofit·SessionManager·PublishedRosterViewModel·Compose PublishedRosterScreen을 Pixel_10 에뮬레이터에서 실행한다. 본인 배정을 웹과 같은 기준값으로 대조하고 병동 전체 보기에서 9일을 선택한다. 최신 dev의 `인원 부족` 접근성 표시와 `미충원 1`의 실제 표시를 확인한다. MainActivity의 전체 탭 이동·SDK 로그인은 이 테스트 범위가 아니다.

## 실행

JDK 21, Node(웹 `.nvmrc`), Android SDK 35, 부팅된 전용 에뮬레이터, 웹 개발 의존성이 필요하다. 18120·18121·5173 포트는 비어 있어야 한다. 외부 운영 서버를 지정하는 옵션은 없다.

```powershell
cd backend
.\gradlew.bat bootJar --offline --no-daemon
cd ../web
npm ci
node node_modules/playwright/cli.js install chromium
cd ..
node scripts/e2e/b12-cross-client.mjs --jar backend/build/libs/nurseflow-backend-0.1.0-SNAPSHOT.jar --serial emulator-18082 --adb C:/Users/jjang/AppData/Local/Android/Sdk/platform-tools/adb.exe
```

`--api-only`를 명시하면 서버 시나리오만 수행한다. 이 모드의 성공은 B12 교차 클라이언트 통과가 아니다. 일반 Vitest/Android 실행에서는 opt-in 검사를 건너뛰며, 통합 실행기가 환경변수·기기 runner argument를 전달한다. 토큰은 메모리에서만 전달하고 JSON 결과에는 허용한 집계 필드만 기록한다. 서버 로그·인증 원문·브라우저 storage state·HAR는 저장하지 않는다.

기존 adb reverse 매핑은 `--no-rebind`로 보존하고, 이번 실행에서 만든 매핑만 정리한다. SIGINT/SIGTERM에서는 비동기 정리를 기다려 소유 Java·Vite·Chromium·검사 자식과 포워딩을 정리한다. `node --test scripts/e2e/process-scope.test.mjs`의 2개 하네스로 자식 종료·다른 프로세스 보존·SIGINT handler 정리 순서를 확인했다. 이는 실제 OS Ctrl+C로 전체 기기 흐름을 독립 재현한 검증은 아니다.

## 시연 기록

- [실행 결과 JSON](verification/b12/result.json)
- 완전 충원: [웹 본인](verification/b12/web-complete-personal.png), [웹 병동](verification/b12/web-complete-ward.png), [웹 버전](verification/b12/web-complete-revision.png), [Android 병동](verification/b12/android-complete.png)
- 미충원: [웹 본인](verification/b12/web-shortage-personal.png), [웹 병동](verification/b12/web-shortage-ward.png), [웹 버전](verification/b12/web-shortage-revision.png), [Android 병동](verification/b12/android-shortage.png)

최신 dev 통합·독립 리뷰 수정 후 최종 실행은 종료 코드 0이며 Android 계측 XML은 2개 통과·실패/오류/건너뜀 0(10.327초), 웹 실연동 Vitest는 1개 통과다. Chromium은 두 달의 본인/병동 표와 공개본 v4를 확인했다. 결과 JSON의 scope는 `web-client-and-android-device`다.

최신 dev 통합 후 별도 검사: backend test·bootJar 성공(410개 중 405통과·5건너뜀), Android 단위 385개 중 381통과·4건너뜀, 앱·계측 APK·Lint 성공. 웹 api:check·typecheck·lint·build, 전체 Vitest `--maxWorkers=2 --testTimeout=15000`에서 749통과·8건너뜀. 모든 최종 검사 실패/오류 0. 기본 5초 웹 실행에서 시간 초과가 있었고 제한 시간·동시 수를 명시해 재검증했다. Node 실행기 구문·취소 하네스 2개·`git diff --check`도 통과했다.

화면 캡처는 실제 출력 PNG를 열어 웹·Android 미충원 1칸 표시를 확인했다. 별도 독립 리뷰에서 P3 3건을 고친 뒤 재검토에서 해결을 확인했으며 추가 P1~P3 발견은 없었다. 리뷰어는 전체 동적 검사를 독립 재실행하거나 GitHub 승인을 제출하지 않았다. 실행이 만든 서버·Vite·adb reverse·읽기 전용 에뮬레이터는 작업 종료 시 정리한다.

## 제한·배포·롤백

실제 Kakao·물리 기기·운영 DB·배포는 검사하지 않는다. 원격 CI 상태는 PR 게시 후 별도 확인한다. 브라우저의 관리자 설정/자동배치/확정 버튼을 전부 클릭하는 시연은 아니며, 그 쓰기 흐름은 실제 서버 API로 실행한다. 서버 API·DB 변경은 없다. 병행한 Android 시연의 기본 staff 쿼리 복구는 별도 [디자인 검증 기록](android-redesign-verification-2026-12-05.md)을 따른다. 롤백은 시연 쿼리 보완과 추가 실행기·테스트·개발 의존성·기록을 되돌리는 것으로 충분하다. 사용자 로컬 DB는 읽거나 변경하지 않는다.
