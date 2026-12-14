<div align="center">

# NurseFlow

**간호사 3교대 근무표를 작성하고, 규칙을 확인하고, 공개하는 앱·웹**

희망 오프 취합부터 자동배치, 공개 전 확인, 공개까지<br>
병동 관리자와 간호사가 같은 근무표를 봅니다.

![Android](https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose-3DDC84?logo=android&logoColor=white)
![Web](https://img.shields.io/badge/Web-React%20%2B%20Vite-646CFF?logo=vite&logoColor=white)
![Backend](https://img.shields.io/badge/Backend-Spring%20Boot-6DB33F?logo=springboot&logoColor=white)
![Status](https://img.shields.io/badge/상태-초기%20시연-orange)

[APK 내려받기](https://github.com/gerrmang/NurseFlow/releases) · [시연 모드로 둘러보기](#서버-없이-둘러보기-시연-모드) · [로컬 실행](#로컬-실행)

</div>

---

## 한눈에 보기

- **누가 쓰나요?** 병동 근무표를 짜는 **병동 관리자**와, 근무를 확인하고 희망 오프를 내는 **간호사**.
- **무엇을 하나요?** 근무 설정과 희망 오프를 바탕으로 월간 근무표 초안을 만들고, 규칙 위반과 빈 칸을 확인한 뒤 간호사에게 공개합니다.
- **규칙은 누가 판단하나요?** 근무표의 필수 규칙(하루 한 근무, Night·Evening 다음 날 Day 금지, 확정된 희망 오프·승인 휴가 칸 배치 금지 등)은 **서버가 최종 판단**합니다. 화면은 서버의 판단을 보여 줄 뿐입니다.
- **지금 단계는?** 가상 병동 데이터로 시연하는 초기 버전입니다. 실제 병원 직원 정보는 쓰지 않습니다.

## 주요 기능

### 병동 관리자

| 단계 | 할 수 있는 일 |
| --- | --- |
| 1. 병동 준비 | 공식 병원 목록에서 병원을 검색해 병동 만들기, 간호사·관리자 초대 링크 발급(24시간 유효, 1회용) |
| 2. 구성원 관리 | 팀 만들기, 간호사 등록, 팀 안 경력순·선임 자격·편성 단계 정리, 구성원 역할·접근 관리 |
| 3. 근무 설정 | 근무 유형(D/E/N) 시간, 팀별·날짜별 필요 인원, 승인된 휴가·반차, 간호사별 근무 형태(일반·D/E 전담·N 전담), Night 정책, 휴일·월 목표시간 |
| 4. 희망 오프 취합 | 간호사 신청 모아 보기, 대리 입력, 확정·반려·철회, 월 한도·마감일 설정 |
| 5. 초안 작성 | 자동배치, 칸을 골라 직접 배치·해제, 배치할 수 없는 이유 확인 |
| 6. 공개 전 확인 | 남은 빈 칸(미충원)과 월 목표시간 미달을 확인하고 공개. 필수 규칙 위반이 있으면 공개가 막힘 |
| 7. 공개 후 수정 | 공개본은 유지한 채 수정 초안을 만들어 다시 공개, 버전 기록과 변경 비교 |

### 간호사

| 할 수 있는 일 | 설명 |
| --- | --- |
| 내 근무 보기 | 오늘·다음 근무, 이번 주, 월별 합계 |
| 병동 전체 근무표 | 공개된 근무표를 병동 전체로 보기. 공개 전 초안은 보이지 않음 |
| 희망 오프 신청 | 마감·한도 안에서 날짜를 골라 신청·철회, 마감 뒤에는 예외 요청. 내 신청 내역 확인 |

> 희망 오프는 **신청만으로 휴무가 보장되지 않습니다.** 관리자가 확정한 날짜부터 그날 근무 배치가 금지됩니다. 공식 휴가·반차는 관리자가 따로 등록합니다.

## 화면

모든 화면은 가상 병동(간호사 24명)의 시연 데이터입니다.

### 웹

| 관리자 홈 | 공개된 근무표 |
| :---: | :---: |
| ![웹 관리자 홈](docs/images/readme/web-admin-home.png) | ![웹 공개 근무표](docs/images/readme/web-published.png) |
| **자동배치 결과 확인** | **간호사 홈** |
| ![웹 자동배치 결과](docs/images/readme/web-draft.png) | ![웹 간호사 홈](docs/images/readme/web-nurse-home.png) |

### Android

| 로그인 | 관리자 홈 | 간호사 홈 | 희망 오프 신청 |
| :---: | :---: | :---: | :---: |
| <img src="docs/verification/android-redesign/00-login.png" width="200" alt="Android 로그인"> | <img src="docs/verification/android-redesign/01-admin-home.png" width="200" alt="Android 관리자 홈"> | <img src="docs/verification/android-redesign/12-nurse-home.png" width="200" alt="Android 간호사 홈"> | <img src="docs/verification/android-redesign/15-off-requests.png" width="200" alt="Android 희망 오프 신청"> |

## 서버 없이 둘러보기 (시연 모드)

서버나 카카오 로그인 없이도 앱과 웹의 모든 화면을 가상 병동으로 둘러볼 수 있습니다.

1. 로그인 화면 아래 **시연 계정으로 둘러보기**를 엽니다.
2. **병동 관리자** 또는 **간호사 이하늘**을 누릅니다.
   - 웹은 아이디 `admin`(관리자) 또는 `a2`(간호사)에 아무 비밀번호를 넣어도 들어갑니다.
3. 화면 위에 시연 모드 표시가 계속 보입니다.

**추천 흐름:** 관리자로 2027년 1월 초안에서 **자동배치 → 공개 전 확인 → 공개**까지 진행한 뒤, 로그아웃하고 간호사 이하늘로 들어가면 방금 공개한 1월 근무가 보입니다.

알아 둘 점

- 바꾼 내용은 서버로 보내지 않습니다. 웹은 새로고침하면, 앱은 앱을 끄면 처음 상태로 돌아갑니다.
- 다음 달 초안의 자동배치·직접 배치·공개, 필요 인원·승인 휴가·근무 형태 같은 주요 근무 설정, 희망 오프 신청·결정은 시연 안에서 실제로 반영됩니다. 구성원·팀 편집, 초대 같은 그 밖의 저장은 "저장되지 않았어요"로 안내합니다.
- 시연 자료는 2026년 12월(공개본)과 2027년 1월(빈 초안)만 들어 있습니다. 다른 달은 빈 화면으로 보입니다.
- 시연용 규칙 검사는 서버 규칙의 핵심만 옮긴 것이라 실제 서버와 결과가 다를 수 있습니다.

자세한 내용: [웹 시연 모드](scripts/demo/README.md#서버-없이-웹만으로-둘러보기-데모-모드) · [Android 시연 모드](android/README.md#서버-없이-시연하기-시연-모드)

## Android 앱 설치 (APK)

1. [Releases](https://github.com/gerrmang/NurseFlow/releases) 페이지에서 최신 버전의 `NurseFlow-v*.apk`를 휴대폰으로 내려받습니다.
2. 파일을 열면 **"출처를 알 수 없는 앱"** 설치 허용을 묻습니다. 설치하려는 브라우저나 파일 앱에 대해 허용을 켜 주세요.
   - 보통 **설정 → 애플리케이션 → 특별한 접근 → 출처를 알 수 없는 앱 설치**에 있습니다(기기마다 메뉴 이름이 조금 다릅니다).
   - 설치가 끝나면 다시 꺼 두어도 됩니다.
3. Android 8.0(API 26) 이상에서 설치할 수 있습니다.

> ⚠️ **NurseFlow 서버에 연결되지 않으면 카카오 로그인은 되지 않습니다.** 지금은 운영 서버를 제공하지 않으므로, 내려받은 APK에서는 **시연 모드**로 둘러봐 주세요. 시연 모드는 네트워크 없이도 동작합니다.

APK는 `v`로 시작하는 태그나 수동 실행으로 GitHub Actions(`.github/workflows/android-release.yml`)가 서명해 Releases에 올립니다. 필요한 설정은 [Android 안내의 릴리스 APK 배포](android/README.md#릴리스-apk-배포)를 참고하세요.

## 로컬 실행

### 저장소 구성

| 경로 | 내용 | 필요 환경 |
| --- | --- | --- |
| [`backend/`](backend/) | Kotlin + Spring Boot API, 로컬 H2 DB | JDK 21 |
| [`android/`](android/) | Kotlin + Jetpack Compose 앱 | Android Studio, Android SDK 35 |
| [`web/`](web/) | React + TypeScript + Vite 웹 | Node.js 22.22 이상 |
| [`scripts/demo/`](scripts/demo/) | 가상 병동 데이터를 채운 로컬 시연 서버 | JDK 21, Node.js 22 |
| [`docs/`](docs/) | 제품 범위, 편성 규칙, API 계약(OpenAPI), 개발 안내 | — |

### 웹만 빠르게 (서버 없이)

```sh
cd web
npm ci
npm run dev
```

`http://localhost:5173`을 열고 시연 계정으로 들어갑니다.

### 백엔드

```sh
cd backend
./gradlew test      # 검사
./gradlew bootRun   # 실행
```

실행에는 `NURSEFLOW_SESSION_SECRET`(32바이트 이상)이 꼭 필요하고, 카카오 로그인에는 `NURSEFLOW_KAKAO_AUDIENCES` 등 키 설정이 필요합니다. 전체 환경 변수는 [백엔드 안내](backend/README.md)를 참고하세요. 키 값은 절대 커밋하지 마세요.

### 웹 + 백엔드

웹 개발 서버는 `/api` 요청을 백엔드(`8080`)로 넘깁니다. 로그인 쿠키 규칙 때문에 반드시 `http://localhost:5173`으로 접속하세요. 카카오 Redirect URI 등은 [웹 안내](web/README.md)를 참고하세요.

### Android

`android/`를 Android Studio에서 열고 SDK 35로 동기화한 뒤 `app`을 실행합니다.

```sh
cd android
./gradlew :app:assembleDebug
```

에뮬레이터는 개발 PC의 백엔드에 `10.0.2.2:8080`으로 접속합니다. 실기기는 PC의 네트워크 주소를 설정해야 하며, HTTP는 디버그 빌드에서만 허용됩니다. 카카오 앱 키 등 로컬 설정은 [Android 안내](android/README.md)를 참고하세요.

### 가상 데이터가 채워진 로컬 서버

실제 서버 API로 가상 병동·팀·간호사·희망 오프를 한 번에 만들어 시연하려면 [B6 가상 데이터 시연](scripts/demo/README.md)을 따르세요(Windows는 `.\scripts\demo\run.ps1`).

## 문서

| 문서 | 내용 |
| --- | --- |
| [MVP 범위](docs/mvp-scope.md) | 시연 범위, 계정과 권한, 인수 기준, 제외 항목 |
| [월간 편성 규칙](docs/monthly-roster-rules-and-two-person-plan.md) | 필수 규칙과 편성 정책 |
| [요구사항](docs/requirements.md) | 기능 요구사항 |
| [API 계약](docs/openapi.yaml) | OpenAPI 명세 |
| [기능 분해](docs/feature-breakdown.md) | 기능 단위와 순서 |
| [Git 흐름](docs/runbooks/git-flow.md) | 브랜치·PR 규칙 |

## 개발 규칙

- 기능 작업은 최신 `dev`에서 `feat/`·`fix/`·`docs/` 같은 작업 브랜치를 만들어 진행하고, `dev` 대상 PR로 검토받습니다.
- 릴리스는 검증한 `dev`를 `main`으로 PR해 올립니다. `main`에 직접 푸시하지 않습니다.
- 가상 데이터만 씁니다. 카카오 키, 실제 간호사 정보, 휴가 사유는 코드·로그·커밋에 넣지 않습니다.
- 자세한 규칙은 [Git 흐름](docs/runbooks/git-flow.md)과 [AGENTS.md](AGENTS.md)를 참고하세요.
