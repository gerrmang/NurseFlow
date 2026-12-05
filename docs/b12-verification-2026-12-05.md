# B12 교차 클라이언트 E2E 검증

2026-12-05(KST). 기존 PR #125 브랜치 `codex/cross-client-e2e`에 최신 `dev` `21e5d84b60496e46c4007bb98eb900debb4f379c`(#119~#124 병합)을 통합하고 재검증했다. 새 브랜치나 worktree는 만들지 않았다.

## 실제 서버·교차 클라이언트 결과

`node scripts/e2e/b12-cross-client.mjs --jar backend/build/libs/nurseflow-backend-0.1.0-SNAPSHOT.jar --serial emulator-18082 --adb C:/Users/jjang/AppData/Local/Android/Sdk/platform-tools/adb.exe` 종료 코드 0.

별도 Spring·메모리 H2·가상 OIDC에서 관리자 생성 → 초대 가입 → 팀·경력·선임 설정 → 수요 입력 → 실제 서버 자동배치 → 검토·명시 확인 → 공개를 수행했다. 웹 React/Chromium과 Android Retrofit/ViewModel/Compose가 같은 서버의 공개 revision·본인 배정 날짜·코드·시작/종료를 읽었다. 데모 응답이나 가로채기로 대체하지 않았다.

| 시나리오 | 월·수요 | 결과 | 공개 revision |
| --- | --- | --- | --- |
| 완전 충원 | 2027-01-09 Day 2칸 | 2배정·미충원0·COMPLETED | 4 |
| 미충원 | 2027-02-09 Day 3칸 | 2배정·미충원1·PARTIAL | 4 |

- 웹 실연동 Vitest 1건 통과. Chromium은 두 달의 본인/병동 표와 버전 기록을 확인했다.
- Android 실제 기기 검사 2건 통과·실패/오류/건너뜀0, XML 시간 8.508초. 미충원1의 실제 표시도 확인했다.
- 필수 규칙 위반0, 확인 없는 확정422, 명시 확인 후 공개, 멱등 공개 일치, 확인 기록, 간호사 초안403·외부 계정 공개표404를 확인했다.

## 재현과 자료

JDK21, Node(웹 .nvmrc), Android SDK35, 부팅된 전용 에뮬레이터, 웹 의존성과 Playwright Chromium이 필요하다. 18120·18121·5173 포트는 비어 있어야 한다.

```powershell
cd backend
.\gradlew.bat test bootJar --offline --no-daemon
cd ../web
npm ci
node node_modules/playwright/cli.js install chromium
cd ..
node scripts/e2e/b12-cross-client.mjs --jar backend/build/libs/nurseflow-backend-0.1.0-SNAPSHOT.jar --serial emulator-18082 --adb C:/Users/jjang/AppData/Local/Android/Sdk/platform-tools/adb.exe
```

`--api-only` 성공은 교차 클라이언트 통과가 아니다. 전체 실행기가 opt-in 환경변수와 runner argument를 전달한다. 토큰은 메모리에서 전달하며 증거에는 허용한 집계만 저장한다. 인증 원문·HAR·storage state·서버 원문 로그는 저장하지 않는다.

- [실행 결과 JSON](verification/b12/result.json)
- 완전 충원: [웹 본인](verification/b12/web-complete-personal.png), [웹 병동](verification/b12/web-complete-ward.png), [웹 버전](verification/b12/web-complete-revision.png), [Android 병동](verification/b12/android-complete.png)
- 미충원: [웹 본인](verification/b12/web-shortage-personal.png), [웹 병동](verification/b12/web-shortage-ward.png), [웹 버전](verification/b12/web-shortage-revision.png), [Android 병동](verification/b12/android-shortage.png)
- 별도 MainActivity 시연은 [Android 디자인 검증](android-redesign-verification-2026-12-05.md)을 따른다. 실제 서버 B12와 앱 내부 가상 시연의 범위는 구분한다.

## 추가 검증과 제한

- backend `test bootJar --offline --no-daemon` 성공. 테스트 결과 415건 중410통과·opt-in5건너뜀·실패/오류0이며 이번 Gradle test는 캐시를 재사용했다. 실제 B12 서버 시나리오는 위 명령으로 새로 실행했다.
- Android 단위419건 중415통과·opt-in4건너뜀·실패/오류0, 앱·계측 APK·Lint 성공. 이후 시연 기기 테스트만 보강하고 해당 APK/Lint와 실제 시연을 다시 실행했다.
- 웹 api:check·typecheck·lint·build 성공. 전체 Vitest `--run --maxWorkers=2 --testTimeout=15000`: 755통과·opt-in8건너뜀·실패0. 500KB 초과 청크 경고는 남는다.
- Node 취소 하네스2건, 실행기 구문·공백 검사 통과. 기존 adb reverse는 보존하고 이번 실행이 만든 매핑만 제거했다. 실행한 서버·Vite·Chromium과 읽기 전용 에뮬레이터를 정리했다.
- 추가 기기 테스트의 정적 독립 재리뷰에서 결함을 확인하지 못했다. 리뷰어가 동적 검사를 독립 재실행하거나 GitHub 승인을 제출한 것은 아니다.

하루 수요만 둔 작은 fixture이며 월 전체 성능·충원율·공정성 평가는 아니다. 관리자 쓰기는 실제 API로 수행했으며 브라우저의 모든 관리자 버튼을 클릭한 시연은 아니다. 실제 Kakao·물리 기기·운영 DB·Figma 픽셀 비교·실제 OS Ctrl+C 전체 흐름은 미검증이다. API/DB/운영 환경변수 변경은 없다. 사용자 로컬 DB는 읽거나 변경하지 않았다. 복구는 PR125의 시연 별칭·실행기·테스트·개발 의존성·검증 기록을 되돌리는 것이다. 병합·운영 배포는 하지 않았다. 원격 CI는 푸시 후 별도로 확인한다.
