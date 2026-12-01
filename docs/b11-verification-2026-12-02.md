# B11 공개 근무표 변경 비교 검증

게시: [PR #95](https://github.com/gerrmang/NurseFlow/pull/95), `feat/client-revision-compare` → `dev`, 일반 PR. 독립 리뷰 수정은 `bc310589`에 반영했다. 원격 Verify는 PR 게시 후 별도 확인하며, 아래 미게시 표기는 각 구현 시점의 이력이다.

## 독립 리뷰와 수정 재확인 (2026-12-02)

별도 에이전트가 `4d5b2d5f...9eae4abd` 전체를 읽기 전용으로 검토했다. 발견은 데스크톱 병동 그리드의 변경 날짜 표시 누락 P3 1건이었다. 날짜 헤더에도 변경 텍스트·테두리·접근성 이름을 연결하고 실제 라우트의 날짜 선택 회귀를 추가했다. 수정 diff 재확인 결과 해결됐으며 남은 조치 가능한 발견 사항은 없다. GitHub 승인 리뷰와는 별개다. 리뷰 에이전트는 실행 검사나 Figma 픽셀 대조를 독립 재실행하지 않았다.

수정 후 웹 `typecheck`·`lint`·전체 Vitest **711개 중 704 통과·기존 opt-in 7 건너뜀·실패 0**·`build` 성공, `git diff --check` 통과. Android/서버 코드는 바뀌지 않아 아래 통합 검증 결과를 재사용했다. 웹 JS 약 562.5kB 청크 경고는 유지된다. 사용자 조건에 따라 같은 브랜치에서 커밋·푸시하고 dev 대상 PR을 게시한다.

## 최신 dev 통합 (2026-12-02)

- 사용자 요청으로 B11 구현을 `7bc82e30`에 체크포인트 커밋한 뒤 원격 dev `4d5b2d5f`(#88·#89·#90·#91 포함)를 통합했다. 공개표 웹 화면, Android 화면·ViewModel·루트의 충돌 4개를 양쪽 기능을 보존해 해결했다.
- 다음/진행 중 근무 갱신, 월별 본인 희망 오프 상태, 역할별 ViewModel 키와 B11 비교를 함께 유지한다. Android는 희망 오프 화면에서 복귀 시 공개표/비교도 재조회하고, 비교에서 권한 회수를 감지하면 희망 오프 카드도 제거한다. 해당 단위 회귀 1개를 추가했다.
- 웹 `api:check`·`typecheck`·`lint`·전체 Vitest **710개 중 703 통과·기존 opt-in 7 건너뜀·실패 0**·`build` 성공. 통합 중 기존 안내 문구/모호한 영역 선택자에 의한 검사 2개를 최신 UI에 맞췄다. JS 약 562kB 청크 경고 유지.
- Android 단위 XML **356개 중 352 통과·기존 opt-in 4 건너뜀·실패/오류 0**. 최초 통합 빌드의 매개변수 순서 충돌과 Lint 들여쓰기 오류는 수정했다. 최종 앱/계측 APK·Lint **BUILD SUCCESSFUL(1분 10초)**, Lint 오류 0·경고 25·정보 5. 최신 APK의 비교 UI **2개 통과(5.121초)**. 마지막 들여쓰기 보정 뒤 단위 전체는 중복 실행하지 않았다.
- backend/OpenAPI는 통합 전후 변경이 없어 같은 소스의 bootJar를 사용한 `scripts/e2e/b11-revision-api.mjs` 재실행 **종료 코드 0**. 서버/API/DB/환경 추가 변경·실제 배포 없음. 원격 CI·독립 리뷰는 이번 푸시 후 별도로 확인해야 한다.
- 롤백은 dev 병합 커밋을 첫 부모 기준 revert해 B11 체크포인트로 돌아가거나 B11 기능 커밋을 되돌린다. 원래 Figma 작업 브랜치는 전환하거나 편집하지 않았다. 아래 최초 구현 시점의 미커밋/미푸시 표기는 당시 이력이다.

- 브랜치: `feat/client-revision-compare`.
- 독립 worktree: `C:\Users\jjang\.codex\worktrees\b11-revision-compare\NurseFlow`.
- 시작: 원격 dev `e0e9bb2f`(#87 포함). 진행 중 병합된 #86의 `cdb3bbf3`를 fast-forward로 반영했다. 원래 `fix/figma-design-audit`의 파일·브랜치·DB를 변경하지 않았다.

## 구현 범위

웹·Android 공개 근무표에서 버전 기록을 열어 현재 공개본과 직전 공개본을 비교한다. 공개 이력·공개 시각·현재/이전 배지, 날짜별 이전/현재 근무 코드·시각, 추가·제거, 최초 공개와 변경 없음, 실패 후 재조회, 변경된 날짜 표시를 제공한다. 웹 비교 행에서 해당 날짜로 돌아갈 수 있다.

병동 전체 응답에는 변경되지 않은 간호사도 포함되므로 전후 배정이 같은 간호사는 비교 행에서 제외한다. 같은 날 복수 근무를 보존하고 코드·시각만 바뀐 근무도 표시한다. 배정 없음은 OF/휴가로 추정하지 않는다. 본인 모드는 본인 비교 API만 호출한다.

공개표·이력·비교 응답의 ward/month/revision/previousRevision을 대조한다. 조회 중 재공개되어 버전이 다르면 비교를 표시하지 않고 공개표 재조회를 안내한다. 월·모드 전환/화면 이탈 뒤 늦은 응답을 무효화한다. 비교 API에서 권한 상실이 확인되면 비교뿐 아니라 기존 공개표도 제거한다. Android 비교 HTTP 요청은 생성 시점 세션 identity에 묶는다.

## Figma 근거와 계약에 따른 차이

- [최신 웹 버전 기록·비교 L5W-6](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=196-9631), 비교 카드 `196:10656`.
- [최신 모바일 버전 기록 L5-7](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=196-11014).
- 두 화면의 상세 디자인 컨텍스트와 이미지를 읽었다. 사용자가 Android 비교 상세에 최신 웹 비교 구성을 모바일로 적용하도록 선택했다. 이전 구상 화면을 최신 기준으로 사용하지 않았다. Figma 문서는 수정하지 않았다.
- 본문 Noto Sans KR, 14/20·캡션 11/14·섹션 제목 16/24, canvas/surface/brand 색, 16px 카드 모서리, 22×22 근무 칩을 적용했다. Android 가변 글꼴은 400/500/700 축을 지정했다. 현재 공개본 행의 오른쪽 아이콘은 원본 `196:11036`을 3배 PNG(54×54)로 내보내 18dp에 배치했다. 이전 이력 행은 임의 버전 조회가 불가능하므로 클릭 화살표를 붙이지 않았다.
- 실제 브라우저에서 1440px 기준 목록 340px, 간격 16px, 비교 카드 796px, 칩 22×22px 및 폰트 적용을 확인했다. 좁은 화면에서는 두 카드를 세로로 배치한다. 기존 공개표/탐색 전체의 Figma 일치를 주장하는 검증이 아니다.
- API는 공개본끼리 현재/직전 비교만 제공한다. 간호사 화면에는 초안·편집자·확인 기록·알림 발송 상태·과거 버전 선택·복사/인쇄 버튼을 만들지 않았다. Figma 예시의 전체 미충원 전후 수치도 비교 응답으로 계산할 수 없어 표시하지 않는다. 배정 제거를 OF로 표시하지 않는다. 시각만 변경된 경우를 구분하도록 코드 아래 근무 시각을 추가했다.

## 자동 검사

웹: `npm run api:check`, `npm run typecheck`, `npm run lint`, `npm run build` 성공. #86 통합 및 실제 공개표 라우트의 날짜 표시/이동·권한 회수 검사를 포함한 최종 전체 Vitest **682개 중 675 통과·기존 opt-in 7 건너뜀·실패 0**. JS 약 551kB 청크 경고와 Noto Sans KR 약 10.4MB 자산을 기록한다.

Android: JDK 21, SDK 경로 지정 후 `:app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug --offline --no-daemon` **BUILD SUCCESSFUL(1분 32초)**. 글꼴·아이콘 보정과 화면 이탈/재진입 회귀까지 단위 XML **336개 중 332 통과·기존 opt-in 4 건너뜀·실패/오류 0**. Lint 오류 0·경고 25·정보 4. 계측 소스 추가 도중 첫 Lint가 `Cannot find a KaModule for the VirtualFile` 내부 오류로 실패했고, 추가 완료 후 재실행에 성공했다. 최종 기록 화면의 중복 버튼 제거는 아래 추가 검증으로 구분한다.

## 실행 검증

### 실제 서버 API

이 checkout의 backend는 수정하지 않고 `bootJar --offline --no-daemon`으로 빌드했다. B6 런타임(가상 OIDC·계정, 별도 메모리 H2, 루프백 18112)을 재사용했다.

```powershell
$env:NURSEFLOW_B11_JAR=(Resolve-Path backend/build/libs/nurseflow-backend-0.1.0-SNAPSHOT.jar).Path
node scripts/e2e/b11-revision-api.mjs
```

종료 코드 0. 최초 공개 이전 이력 없음 → 최초 공개의 previousRevision=null → 공개본에서 수정 초안 복사 → 재확정 전 기존 공개 revision 유지 → 간호사 교체 후 재확정 → 본인/병동 비교와 공개 이력의 버전·배정 일치 → 다른 계정 404·간호사 기록 없는 관리자 본인 조회 403 확인. 첫 fixture는 requirements 쓰기 응답을 전체 roster로 오인해 실패했고, 쓰기 뒤 GET으로 조회하도록 수정한 뒤 통과했다. 토큰·요청 원문·서버 로그를 출력하지 않았다. 런타임은 성공/실패 모두 자신이 만든 서버만 종료한다.

이 검사는 API 실연동이며 두 클라이언트를 동시에 조작하는 B12 완료 검증이 아니다. 실제 Kakao 인증은 실행하지 않았다.

### Android 에뮬레이터

읽기 전용 작업용 Pixel_10 `emulator-18082`에 최신 APK·계측 APK를 설치하고 `RevisionScreenUiTest`를 실행했다. 최초 공개 안내, 현재/직전 비교 진입·복귀, 야간의 다음 날짜 시각, 배정 없음과 OF 구분 2개 통과(`OK (2 tests)`). 계측 데이터는 가상이다.

- [버전 기록 캡처](verification/b11/android-history.png)
- [비교 상세 캡처](verification/b11/android-comparison.png)

최종 표시 보정: 기록 화면의 중복 비교 버튼을 제거하고 Figma처럼 `현재 공개` 행을 눌러 진입한다. 보조 설명 글꼴은 12sp/Regular로 맞췄다. 이후 `:app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug --offline --no-daemon` **BUILD SUCCESSFUL(1분 19초)**, 최신 APK 재설치 후 계측 **2개 통과(6.301초)**. 위 캡처는 이 최종 실행에서 갱신했다. 단위 검사는 직전 336개 결과이며 이 표시 보정 뒤 중복 실행하지 않았다.

## 영향·롤백·인계

- 서버/API 계약/DB/환경변수 변경 없음. 기존 A17 GET API를 소비한다. 제품 데이터 쓰기 기능은 추가하지 않았다.
- 배포 영향: 웹·Android 클라이언트와 글꼴/아이콘 자산. 실제 배포·원격 CI·독립 리뷰·PR 생성/병합은 하지 않았다.
- 롤백: B11 클라이언트 변경·자산을 되돌리면 기존 공개표로 복귀한다. 서버 데이터 복구는 필요하지 않다.
- 남은 기존 PR이 병합되면 같은 B11 브랜치에 최신 dev를 반영해 공개표 화면 충돌과 회귀를 확인한다. 특히 #88·#91과 공개표 파일이 겹칠 수 있다. B12는 B11 병합 후 최신 dev에서 별도 브랜치로 시작한다.
