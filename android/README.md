# NurseFlow Android

Kotlin + Jetpack Compose 앱입니다. Kakao 로그인·세션·내 병동 목록(B1), 공개 근무표 조회(B9a), 초대 관리·가입(B3a), 병원 검색·병동 생성(B4a), 팀·간호사·구성원 관리(B5a)를 연결합니다. B5a 검증 범위와 미실행 항목은 [검증 기록](B5a-verification.md)을 확인하세요.

## 서버 없이 시연하기 (시연 모드)

로그인 화면 아래 **시연 계정으로 둘러보기**에서 `병동 관리자` 또는 `간호사 이하늘`을 누르면 서버·Kakao 키·네트워크 없이 에뮬레이터나 기기에서 앱 전체를 둘러볼 수 있습니다. 화면 위에 `시연 모드 · 가상 병동이며 저장되지 않아요`가 계속 보입니다.

- 읽기: `app/src/main/assets/demo/demo-data.json`에 녹화한 응답(가상 B6 병동, 간호사 24명, 이번 달 공개 근무표, 다음 달 빈 초안·희망 오프)으로 답합니다. 실제 화면·ViewModel·Retrofit 클라이언트를 그대로 쓰고, OkHttp 맨 끝의 `DemoInterceptor`가 네트워크 대신 응답합니다.
- 쓰기: 앱 안의 가상 병동(`core/demo/DemoWorld.kt`, 웹 데모 `demoWorld.ts`를 옮김)이 받습니다. 다음 달 초안의 자동배치·칸 배치·해제·공개, 공개 후 수정 초안·수정 취소, 승인 휴가·반차, 필요 인원, 근무 형태, 희망 오프 신청·확정·반려·철회가 실제로 반영됩니다. 관리자로 공개한 뒤 로그아웃하고 간호사 이하늘(A2)로 들어가면 공개된 근무가 보입니다. 규칙 검사는 서버 필수 규칙의 핵심만 옮긴 것이라 실제 서버와 결과가 다를 수 있습니다.
- 그 밖의 쓰기(팀·간호사·근무 유형 편집, 초대 등)는 `DEMO_READ_ONLY`로 거절해 저장되지 않았다고 보여 줍니다.
- 세션은 메모리에만 두고(Keystore·DataStore를 쓰지 않음) 앱을 끄면 처음으로 돌아갑니다. 시연에서 로그아웃하면 실제 로그인 화면으로 돌아갑니다. 실제 계정·서버 요청은 시연 경로를 지나지 않습니다.
- 녹화한 달이 고정(현재 2026년 12월·2027년 1월)이라 다른 달은 "시연 자료에 없는 화면"으로 보입니다. 다시 녹화하려면 저장소 루트에서 `backend`의 bootJar를 만든 뒤 `node scripts/demo/record-android-demo.mjs --jar backend/build/libs/nurseflow-backend-0.1.0-SNAPSHOT.jar`를 실행합니다(JDK 21, Node 22). 가상 데이터만 기록하고 토큰은 저장하지 않습니다.

## 로컬 실행

JDK 17 이상과 Android SDK 35가 필요합니다. `android/local.properties`는 Git에서 제외됩니다. 실제 키를 문서나 커밋에 넣지 마세요.

| 로컬 설정 | 용도 |
| --- | --- |
| `sdk.dir` 또는 `ANDROID_HOME` | 설치된 Android SDK 경로 |
| `kakao.nativeAppKey` 또는 환경변수 `KAKAO_NATIVE_APP_KEY` | Kakao 앱의 네이티브 앱 키 |
| `nurseflow.apiBaseUrl` | 디버그 API 주소. 기본 `http://10.0.2.2:8080/` |
| `nurseflow.releaseApiBaseUrl` 또는 환경변수 `NURSEFLOW_RELEASE_API_BASE_URL` | 릴리스 HTTPS API 주소. 기본은 연결되지 않는 `https://api.nurseflow.invalid/` |
| `nurseflow.versionName`·`nurseflow.versionCode` 또는 `NURSEFLOW_VERSION_NAME`·`NURSEFLOW_VERSION_CODE` | 앱 버전. 기본 `0.1.0`·`1`. CI는 태그에서 채움 |
| `nurseflow.signing.storeFile`·`storePassword`·`keyAlias`·`keyPassword` 또는 `NURSEFLOW_SIGNING_STORE_FILE`·`_STORE_PASSWORD`·`_KEY_ALIAS`·`_KEY_PASSWORD` | release 서명. 네 값이 모두 있을 때만 서명하고, 없으면 `app-release-unsigned.apk`를 만듭니다. 키 파일(`*.jks`)은 커밋하지 않습니다 |

### 릴리스 APK 배포

`.github/workflows/android-release.yml`이 `v0.2.0` 같은 태그 푸시나 Actions 화면의 수동 실행으로 서명된 APK를 빌드해 GitHub Release에 첨부합니다. 필요한 Secrets는 `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`, `KAKAO_NATIVE_APP_KEY`이고, 서버 주소는 저장소 Variable `NURSEFLOW_RELEASE_API_BASE_URL`(HTTPS)입니다. 서버 주소가 없으면 APK는 데모 모드로만 쓸 수 있습니다. 실행 요약에 카카오 콘솔에 등록할 릴리스 키 해시가 표시됩니다.

Kakao Developers에서 Android 패키지 `com.nurseflow.app`, 사용 중인 서명의 키 해시, Kakao 로그인과 OpenID Connect 설정을 확인하세요. 디버그 로그인 실패 화면에는 키 해시 확인 안내가 표시됩니다. SDK 오류 원문·토큰은 로그에 기록하지 않습니다. 백엔드도 같은 앱에 대한 Kakao audience를 허용해야 합니다. [Kakao 공식 Android 문서](https://developers.kakao.com/docs/ko/kakaologin/android)를 참고하세요.

`android/`에서 실행합니다.

```powershell
./gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

로그아웃된 테스트 기기/에뮬레이터가 연결돼 있으면 `./gradlew.bat :app:connectedDebugAndroidTest`로 실제 Keystore/DataStore의 암호화 저장·세션 복원·폐기를 검사할 수 있습니다. 인증 공급자는 가짜 구현이며 Kakao 키나 실제 계정은 필요하지 않습니다. 기존 저장 세션이 있으면 덮어쓰지 않고 테스트를 건너뜁니다.

기기에 APK를 설치하려면 연결한 기기에서 `./gradlew.bat :app:installDebug`를 실행합니다. 에뮬레이터는 호스트 서버에 `10.0.2.2`로 접속하며, 실기기는 접근 가능한 개발 서버 주소를 설정해야 합니다. HTTP는 디버그 빌드에서만 허용됩니다.

## 세션과 데이터 경계

- Kakao SDK ID 토큰과 매번 생성한 nonce를 `POST /api/v1/auth/kakao/session`에 전달합니다.
- NurseFlow access token은 메모리에만, refresh token은 Android Keystore의 AES-GCM으로 암호화해 DataStore에 저장합니다. 백업·기기 이전에서 앱 데이터를 제외합니다.
- 앱 시작 시 refresh token으로 복원합니다. 오프라인이면 저장된 토큰을 보존하고 재시도 화면을 제공합니다.
- 인증 API와 일반 API의 HTTP 클라이언트를 분리합니다. 일반 GET 조회는 끊긴 유휴 연결을 복구하고, 401은 갱신 후 한 번만 재시도하며 동시 401은 mutex로 갱신을 공유합니다. 인증 API는 매번 새 연결을 사용하고 토큰 회전 요청의 전송 오류 자동 재시도는 끕니다.
- refresh 거절은 로컬 세션을 폐기합니다. 로그아웃은 메모리 인증을 폐기하고 Keystore 암호화 키를 먼저 삭제한 뒤 저장된 암호문을 제거합니다. DataStore 삭제가 실패해도 키 폐기가 성공하면 재시작 후 잔존 암호문을 복호화할 수 없습니다. 읽기는 키를 새로 만들지 않으며, 새 로그인 저장만 키를 생성합니다. 암호문 삭제 오류는 로그아웃 재시도 화면으로 안내합니다. 오프라인에서는 서버 측 철회를 보장할 수 없습니다.
- 앱 로그아웃은 Kakao SDK의 기기 토큰 캐시를 먼저 동기적으로 정리하고 NurseFlow 세션을 폐기·철회합니다. Kakao 서버에 SDK 로그아웃 요청을 보내지 않으므로 늦은 SDK 응답이 새 로그인 토큰을 지우지 않습니다. Kakao 계정·브라우저 SSO 세션 종료나 연결 해제는 수행하지 않으며, Kakao 서버의 SDK 토큰 철회와 NurseFlow 서버 세션 철회를 구분합니다. SDK 캐시 정리 오류가 나도 NurseFlow 로그아웃은 수행합니다.
- `GET /api/v1/me`와 `GET /api/v1/wards`를 소비합니다. 역할은 서버 응답을 표시하며 근무표 유효성·권한 판단을 대신하지 않습니다.
- 초대 토큰 입력·초대/프로필/병동 생성 API와 서버 근무표 조회는 B1 범위에 포함하지 않습니다.

검증 결과와 실로그인 후속 확인은 [B1 검증 기록](B1-verification.md)에 정리합니다.

## 초대 관리와 가입 (B3a)

- 개발용 초대 링크는 `nurseflow://invite#token=<43자>`입니다. **운영 링크가 아니며**, HTTPS App Links는 운영 도메인이 정해진 뒤의 후속 작업입니다. Kakao OAuth 복귀 스킴(`kakao{키}://oauth`)과는 별개입니다.
- 메신저가 사용자 스킴을 링크로 표시하지 않으면 병동 목록의 `초대 링크 붙여넣기`를 씁니다. 앱이 클립보드를 직접 읽지 않으며, 같은 스킴·호스트·fragment 토큰 형식만 받습니다.
- 토큰은 fragment로만 받아 `preview`·`redeem` 요청 본문으로 보냅니다. 대기 중인 초대는 프로세스 메모리에만 둡니다. 로그아웃·계정 변경·가입 완료·취소 때 지워지고, 프로세스가 재시작되면 링크를 다시 열어야 합니다.
- 초대 쓰기 요청(발급·재발급·철회·가입)은 자동 재시도하지 않는 별도 HTTP 클라이언트로 보냅니다. 응답이 유실되면 가입은 `결과 확인`으로 소속을 조회하고, 관리자 작업은 목록을 다시 불러옵니다.
- 서버가 `inviteUrl`을 주지 않으면 debug 빌드는 `INVITE_LINK_BASE`(`nurseflow://invite`)로 링크를 만들고, release 빌드는 링크를 만들지 않습니다.

검증 결과와 실서버 가입 E2E 절차는 [B3a 검증 기록](B3a-verification.md)에 정리합니다. 실서버 E2E는 `backend/`의 `AndroidInvitationE2eServerTest`(`NURSEFLOW_INVITE_E2E=true`, loopback 18085·18086)와 기기의 `InvitationJoinDeviceTest`(`-e inviteE2e true`)를 함께 실행합니다.

## 로컬 서버 연동 기기 회귀 검사

`RealBackendSessionDeviceTest`는 가상 관리자·간호사의 역할 표시, 계정 전환 시 화면 폐기, 실제 access token 만료 뒤 401과 단일 refresh 회전을 검사합니다. Android 화면과 HTTP 클라이언트, Spring 인증 필터·서비스·H2는 실제 구현을 사용하며 Kakao OIDC 공급자만 가짜입니다. 별도 메모리 토큰 저장소와 메모리 DB를 사용하므로 기존 앱 자격정보와 사용자 DB를 덮어쓰지 않습니다.

첫 번째 PowerShell의 `backend/`에서 실행합니다. 서버는 loopback의 18081(API)·18082(테스트 제어)에만 열리고, 기기 검사 종료 또는 10분 뒤 종료됩니다. 이 fixture는 테스트 소스에만 있으며 배포 파일에 포함되지 않습니다.

```powershell
$env:NURSEFLOW_ANDROID_E2E = 'true'
./gradlew.bat test --tests com.nurseflow.support.AndroidSessionE2eServerTest
Remove-Item Env:NURSEFLOW_ANDROID_E2E
```

두 번째 PowerShell의 `android/`에서 실행합니다(`adb`는 Android SDK의 `platform-tools/adb.exe`). 첫 번째 서버의 `http://127.0.0.1:18082/stats`가 응답한 뒤 기기를 연결합니다.

```powershell
./gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
adb reverse tcp:18081 tcp:18081
adb reverse tcp:18082 tcp:18082
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e backendE2e true -e class com.nurseflow.app.core.session.RealBackendSessionDeviceTest com.nurseflow.app.test/com.nurseflow.app.test.IsolatedSessionTestRunner
adb reverse --remove tcp:18081
adb reverse --remove tcp:18082
```

이 검사는 2초 토큰 수명과 서버의 기본 시간 오차 허용을 실제로 기다리므로 1분 이상 걸립니다. 일반 기기 테스트에서는 명시적 `backendE2e=true`가 없으면 건너뜁니다. 두 실제 Kakao 계정의 인증 전환을 검증하는 검사는 아닙니다.

## Activity 재생성과 인증 콜백 회귀 검사

`ActivityRotationDeviceTest`는 실제 `MainActivity`·Compose 화면·ViewModel·HTTP 클라이언트를 사용합니다. 로그인 버튼을 누른 뒤 `ActivityScenario.recreate()`로 Activity 인스턴스를 교체하고, 이전 Activity가 파괴된 것도 확인합니다. 이후 Kakao SDK 형식의 성공·취소·오류 콜백을 전달해 로그인 완료 또는 재로그인을 검사합니다. 복원 재시도의 성공·실패도 실제 Activity 재생성 전후로 확인합니다.

로그인 완료·취소·오류 검사에서는 외부 SDK 호출만 `KakaoLoginSdk`의 가짜 구현으로 교체합니다. `KakaoLoginClient`의 콜백 변환·취소 처리, 로그인 ViewModel, nonce 생성, 세션 HTTP 요청은 실제 코드입니다. 가짜 HTTP 서버는 기기 loopback에만 열리고 가상 토큰·사용자만 사용합니다.

추가 전환 검사는 Activity 재생성 후 KakaoTalk 실패 콜백으로 계정 로그인을 유도합니다. 가짜 계정 콜백으로 nonce 유지와 로그인 완료를 검사하며, 별도 진단은 실제 Kakao SDK가 파괴된 Activity Context로도 `AuthCodeHandlerActivity`를 시작하고 `FLAG_ACTIVITY_NEW_TASK`를 사용하는지 확인합니다. 진단은 가짜 앱 키를 사용하고 외부 브라우저·선택기 Intent를 차단합니다. 실제 KakaoTalk·브라우저 인증 화면과 OAuth 딥링크 복귀는 검증 범위에 포함되지 않습니다.

`IsolatedSessionTestRunner`는 테스트 Application을 사용해 시작 시 사용자 저장 세션을 읽거나 갱신하지 않습니다. 앱의 기본 실행은 기존 Application과 SDK 구현을 그대로 사용합니다. 다음 명령으로 실행합니다.

```powershell
./gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class com.nurseflow.app.ui.ActivityRotationDeviceTest com.nurseflow.app.test/com.nurseflow.app.test.IsolatedSessionTestRunner
```

PR Verify는 JVM 테스트 실행과 앱·계측 테스트 APK 컴파일을 수행합니다. 기기 계측 테스트 실행은 연결된 테스트 기기에서 별도로 수행합니다.

## 토큰 삭제 실패 후 프로세스 재시작 검사

위 APK를 설치한 뒤 `android/`에서 다음 스크립트를 실행합니다. `adb`가 PATH에 없으면 `-Adb`에 SDK의 `platform-tools/adb.exe` 경로를 전달하세요.

```powershell
./scripts/verify-logout-restart.ps1 -Serial emulator-5556
```

첫 단계는 실제 Android Keystore·DataStore에 가상 세션을 저장하고 암호문 삭제와 서버 철회 실패를 주입합니다. 암호문이 남고 키는 폐기된 것을 확인한 뒤 스크립트가 `am force-stop`으로 앱을 종료합니다. 두 번째 단계는 이전과 다른 OS 프로세스임을 확인하고, 삭제가 계속 실패해도 refresh 요청 없이 복원이 차단되는지 검사합니다. 삭제 복구 뒤 로그아웃 완료도 확인합니다. 별도 테스트 파일과 `nurseflow_test_` 키 별칭만 사용합니다. 두 단계는 일반 기기 검사에서 건너뛰며, 스크립트는 실제 성공 status와 테스트 수를 검사합니다.

## 실제 SDK와 OAuth 거절 딥링크 복귀 검사

등록된 네이티브 앱 키로 빌드한 APK에서 다음 클래스를 **별도 계측 프로세스로 단독 실행**합니다. 앱 키 값이나 계정 정보는 명령에 넣지 않습니다.

```powershell
adb shell am instrument -w -r -e oauthReturnProbe true -e class com.nurseflow.app.ui.OAuthReturnDeviceTest com.nurseflow.app.test/com.nurseflow.app.test.IsolatedSessionTestRunner
```

실제 MainActivity를 재생성하고 실제 SDK 인증 Activity를 시작합니다. 외부 브라우저 호출만 차단한 뒤 `access_denied` 딥링크를 Android가 manifest 설정으로 라우팅하도록 합니다. SDK가 전달한 오류 내용, 로그인 화면 복귀, 미인증 상태와 서버 로그인 요청 0회를 확인합니다. `INSTRUMENTATION_STATUS_CODE: 0`과 `OK (1 test)`가 성공 기준이며, 키 미설정 또는 단독 실행 조건 미충족으로 건너뛴 결과를 성공으로 보지 않습니다.

이 검사는 실제 OS 라우팅과 SDK의 거절 응답 처리를 검증합니다. 실제 KakaoTalk·브라우저에서 계정 인증·동의에 성공하고 정상 OAuth code를 교환하는 경로는 별도 실계정 인수 검증 대상입니다.

## 서버 로그아웃 지연과 재로그인 경합 검사

`AppContainerLogoutDeviceTest`는 실제 AppContainer·Kakao 콜백 변환·HTTP 클라이언트와 기기 내 목업 서버를 사용합니다. 이전 세션의 서버 철회 응답을 멈춘 동안 SDK 기기 캐시와 NurseFlow 로컬 세션이 먼저 지워지는지 확인하고, 새 로그인 뒤 이전 철회의 성공·실패 응답을 풀어도 새 SDK 토큰·NurseFlow 토큰이 유지되는지 검사합니다. SDK 캐시 삭제 오류가 앱 로그아웃을 취소하지 않는 검사도 포함합니다. SDK 캐시는 가짜 구현이며 실제 계정의 Kakao 서버 로그아웃을 호출하지 않습니다.

```powershell
adb shell am instrument -w -e class com.nurseflow.app.core.session.AppContainerLogoutDeviceTest com.nurseflow.app.test/com.nurseflow.app.test.IsolatedSessionTestRunner
```

실제 외부 인증 성공·두 실제 계정 전환·기기 이전과 네트워크 차단을 포함한 전체 기기 E2E는 이 경합 검사로 대체하지 않습니다.

## B3a 초대 발급 설정과 알려진 제한

- 병동 목록에는 서버가 제공한 병원명을 함께 표시합니다. 기존 병동처럼 `hospitalName`이 null이거나 생략되면 병동명과 역할만 표시합니다.
- 발급·재발급에는 빌드의 `INVITE_LINK_BASE`가 필요합니다. debug는 개발용 `nurseflow://invite`이며 release 기본값은 비어 있어 발급·재발급 버튼과 API 호출을 차단합니다. 서버의 `inviteUrl`은 발급 뒤에야 알 수 있으므로, 서버 설정만 믿고 먼저 PENDING 초대를 만들지 않습니다. 기존 초대 조회·철회는 유지합니다.
- release 초대 발급은 운영 도메인·HTTPS App Links 검증과 빌드의 링크 기반 주소 설정을 함께 마련한 후 별도 작업으로 활성화합니다. 현재 사용자 정의 스킴은 다른 앱이 같은 스킴을 등록할 수 있는 개발용이며 운영 링크로 사용하지 않습니다.
- 초대 토큰은 프로세스 메모리에만 둡니다. Kakao 로그인 화면에 있는 동안 앱 프로세스가 종료되면 복귀 후 초대가 사라질 수 있으므로 받은 링크를 다시 열어야 합니다. 영구 저장으로 우회하지 않습니다.

## B8a 희망 오프

병동 카드의 **희망 오프**에서 간호사는 월별 본인 신청·상태·이력을 보고 날짜를 골라 한 건씩 제출합니다. 마감 전 미확정 신청은 철회할 수 있습니다. 마감 뒤에는 예외 요청으로 제출하며 본인 철회는 불가하고, 관리자 확정 전 편성에 반영되지 않습니다. 월 한도는 본인이 낸 신청·확정 상태만 세며 반려·철회·관리자 대리 입력은 제외합니다.

관리자는 월별 취합, 간호사·상태·마감 후 예외 필터, 편성 대상 간호사 대리 입력, 확정·반려·철회와 월 한도·마감일 설정을 사용합니다. 확정과 확정분 철회는 초안 재검증에 영향을 주고 기존 공개본은 유지합니다. 서버가 권한·마감·한도·상태 전이·배치 금지를 최종 판정합니다. 사유 입력과 공식 휴가 결재는 없습니다.

저장 결과가 불명확하면 자동 재전송하지 않습니다. 최신 목록과 이력을 확인하고 **최신 목록 확인 후 계속**으로 재개합니다. 재조회·화면 이탈 때 미저장 입력은 초기화될 수 있습니다. 마감 절대시각은 기기 시간대로 표시하며, 서버 현재시각과 병동 시간대가 응답에 없어 기기 시각이 틀리면 안내와 서버 판단이 다를 수 있습니다.

실행 명령·검증 결과·미검증 항목은 [B8a-verification.md](B8a-verification.md)를 확인하세요. 실제 Kakao 인증과 가상 OIDC로 확인한 실서버 연동은 구분합니다.

기기 인수는 앱·테스트 APK를 빌드하고 `node android/scripts/b8a-server.mjs`로 고립된 서버를 실행한 뒤, 저장소 루트에서 아래처럼 실행합니다. 사용자 데이터와 분리된 테스트 에뮬레이터를 지정하세요.

```powershell
./android/scripts/verify-off-requests.ps1 -Serial emulator-18082 -WithServer
```

`adb`가 PATH에 없으면 `-Adb <SDK의 platform-tools/adb.exe 경로>`를 전달합니다. 스크립트는 화면 7개와 두 계정 실서버 1개가 모두 성공했는지 확인하며, `adb`의 종료 코드가 0이어도 JUnit 실패·건너뜀은 실패로 처리합니다. 로그와 가상 관리자·간호사 화면은 무시되는 `app/build/b8a-device-results/`에 저장합니다.

### Windows에서 에뮬레이터가 ADB에 보이지 않을 때

기본 포트 재시도 전에 `netsh interface ipv4 show excludedportrange protocol=tcp`로 Windows 예약 범위를 확인합니다. 이 작업 환경에서는 `5517~5616`이 예약돼 기본 에뮬레이터 포트 `5554~5585`에 바인딩할 수 없었습니다. Windows 예약 설정을 바꾸지 않고 빈 포트를 지정할 수 있습니다.

```powershell
emulator -avd <검증용 AVD> -no-snapshot -ports 18082,18083
adb devices -l
```

콘솔 18082·ADB 18083이 비어 있는지 먼저 확인하고, 표시된 USB 디버깅 허용을 처리합니다. `adb devices -l`에서 실제 `device` 상태인 serial을 사용하세요. 같은 기기가 TCP 별칭으로도 표시되면 미인증 별칭 대신 인증된 `emulator-18082`를 선택합니다. `offline`·`unauthorized` 상태나 APK 컴파일만으로 기기 인수를 완료 처리하지 않습니다.

## B8a 리뷰 회귀 검사

희망 오프는 화면 회전 등 구성 변경 중 전송을 유지하고 실제 이탈 때 취소합니다. 정책과 목록의 한도가 조회 중 바뀌면 조회만 한 번 다시 시도하며, 간호사 기록 미연결은 역할 상실과 구분해 관리자 문의와 재조회를 안내합니다. `scripts/verify-off-requests.ps1 -Serial <serial> -Adb <adb>`는 Compose 화면 8개와 실제 Activity 재생성 중 신청·확정 응답 지연 2개를 실행합니다. `-WithServer`는 기존 두 계정 Spring 인수 1개를 추가합니다. 이번 수정의 실행 결과와 생략 검사는 `B8a-verification.md`의 2026-11-26 절을 따릅니다.

## B7a 관리자 근무 설정

내 병동의 **근무 설정** 또는 팀·간호사·구성원 관리의 **근무 설정**에서 진입합니다. A8/A9/A10과 기존 초안·승인 부재 서버 API를 사용합니다(dev `db5e412` 기준).

- 근무 유형: D/E/N 시간·자정 경과·휴게·인정·월 목표 환산, 변경 영향 확인 후 저장, 비활성화·재활성화. 기존 OTHER는 조회·비활성화만 가능합니다.
- 팀별 필요 인원: 대상 월 초안 조회·명시 생성, 날짜·팀·근무·자격별 수요 전체 교체, 서버 선임 칸·미충원 표시. 기존 필요 자격은 조회할 수 없어 입력을 자동 복원하지 않습니다. 기존 배치가 있으면 먼저 후속 배치 편집에서 해제해야 합니다.
- 승인 부재: 승인 VY·반차 등록·수정·삭제, 병동 시간대 입력. 사유는 수집하지 않습니다. 미변경 시간은 원본 초·나노초·오프셋을 보존합니다.
- 근무 형태: 일반·D/E 전담·N 전담 조회·저장. 조회 실패는 일반 근무로 간주하지 않습니다. 같은 간호사의 근무 형태는 마지막 저장값이 적용됩니다.

다른 화면과 충돌하면 최신 값을 다시 확인합니다. 저장 결과를 확인하지 못하면 재전송을 막고 서버 값을 조회한 뒤 **최신 결과 확인했어요**를 눌러 진행합니다. 화면 종료 중 보낸 변경도 재진입 시 서버에서 확인합니다. 일정 유효성은 서버가 최종 판정합니다.

B7a 자체에는 희망 오프, OF/SOF, 팀 간 지원 허용, 휴일·목표시간 정책, Night 순환, 배치 편집·자동배치·확정을 포함하지 않습니다. 휴일·목표시간 후속 구현은 아래 절을 확인하세요. 검사 명령·실서버/기기 결과·미검증 범위는 [B7a 검증 기록](B7a-verification.md)을 확인하세요.

## 휴일 달력·목표시간 설정 (A13 후속)

- 내 병동의 관리자 전용 **휴일·목표시간 설정**에서 월별 달력과 목표시간 정책을 설정한다.
- 병동 지정·국가 공휴일·주말을 구분한다. 날짜 편집은 달력에 적용한 뒤 전체 교체를 확인하고 저장한다. 전체 지정 삭제도 확인을 거친다.
- 정책은 분 단위이며 시간·분을 함께 표시한다. Night 전담의 빈 값은 일반 값 사용, 0은 명시적 0분이다. 월 목표 요약은 서버 값을 사용한다.
- 달력·정책 공통 ETag, 다른 편집 입력 보존, 412 시 최신 조회, 불확실한 저장의 자동 재전송 차단과 결과 확인을 지원한다. 공휴일 가져오기 실패는 기존 입력을 유지한다.
- 세션 소유 ViewModel이 회전 중 입력·요청을 유지한다. 화면을 나가면 미저장 입력을 폐기하고, 권한 상실 시 관리 데이터를 비운다. 프로세스 종료 후 입력 복원은 지원하지 않는다.
- 갱신 시각은 UTC로 표시한다(A13 API에 병동 시간대 없음). 개인별 시간 진단·자동배치·간호사 공휴일 표시는 이번 범위 밖이다.
- 기본 검사: `:app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug`. 격리된 B5a 가상 OIDC·Spring 환경에서 `NURSEFLOW_HOLIDAY_ANDROID_E2E=1`로 `HolidaySettingsRealServerTest`를 실행한다. 상세는 [검증 기록](holiday-settings-verification.md).
