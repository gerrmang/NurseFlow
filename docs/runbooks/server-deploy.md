# NurseFlow 서버·웹 배포 안내서 (무료 서버 1대)

이 문서는 개발자가 아니어도 순서대로 따라 하면 **돈을 쓰지 않고** NurseFlow 서버와 웹을 인터넷에 올리고, Android APK로 Kakao 로그인을 포함한 기능을 체험할 수 있게 쓴 안내서다. 명령은 그대로 복사해 붙여 넣으면 된다. `<꺾쇠>`로 된 부분만 자기 값으로 바꾼다.

- 서버: **Oracle Cloud Always Free** 가상 서버(ARM, 서울 리전)
- 주소: **DuckDNS** 무료 서브도메인(예: `nurseflow-demo.duckdns.org`)
- HTTPS 인증서: Caddy가 Let's Encrypt에서 무료로 자동 발급·갱신

무료 조건은 2026-12-12에 각 회사 공식 문서로 확인했다. 조건은 예고 없이 바뀔 수 있으므로(실제로 Oracle은 2026년 6월 무료 ARM 한도를 절반으로 줄였다) 가입 전에 링크를 한 번 더 확인한다.

## 전체 그림

```
휴대폰 APK ─┐
            ├─ https://<이름>.duckdns.org ─▶ [Oracle 무료 서버 1대]
웹 브라우저 ─┘                                ├─ Caddy: HTTPS 인증서 자동 발급, 웹 화면 제공
                                              │         /api/v1/* 요청은 아래 서버로 전달
                                              └─ NurseFlow 서버(Spring Boot) + H2 DB 파일
```

- 웹 화면과 API가 **같은 주소**에 있어야 한다. 로그인 쿠키가 `SameSite=Strict`라 주소가 다르면 웹 로그인이 유지되지 않는다. 이 구성은 서버 1대에 둘을 함께 올리므로 이 조건을 그대로 지킨다.
- 배포 파일은 저장소의 `deploy/` 폴더에 있다. 무료 환경이라고 바꿀 파일은 없다.

| 파일 | 역할 |
| --- | --- |
| `deploy/docker-compose.yml` | 서버와 웹+Caddy 두 컨테이너를 함께 띄운다 |
| `deploy/Dockerfile.backend` | 서버 소스를 빌드해 실행 이미지를 만든다 |
| `deploy/Dockerfile.web` | 웹 소스를 빌드해 정적 파일을 Caddy 이미지에 넣는다 |
| `deploy/Caddyfile` | HTTPS, `/api/v1` 전달, 화면 새로고침 대응(SPA 폴백), 캐시 규칙 |
| `deploy/.env.example` | 환경변수 템플릿. 서버에서 `.env`로 복사해 값을 넣는다(Git에 올리지 않음) |
| `deploy/backup-h2.sh`, `deploy/restore-h2.sh` | DB 백업·복구 |

준비물: 신용카드 또는 체크카드 1장(본인 확인용, 아래 참고), GitHub 또는 Google 계정(DuckDNS 로그인용), Kakao Developers의 NurseFlow 앱, Android Studio가 설치된 PC.

### 왜 이 조합인가

| 후보 | 비용 | 이 프로젝트에 맞는가 |
| --- | --- | --- |
| **Oracle Cloud Always Free (선택)** | 0원. ARM 2코어·12GB 메모리, 디스크 200GB, 월 10TB 전송까지 기간 제한 없음 | 지금 `deploy/` 구성을 그대로 쓴다. H2 DB 파일이 디스크에 계속 남는다 |
| Render 무료 플랜 | 0원 | **지금은 맞지 않다.** 15분 동안 요청이 없으면 잠들고 깨는 데 약 1분 걸린다. 디스크가 임시라 잠들거나 재배포할 때 H2 DB 파일이 사라진다. 무료 PostgreSQL은 만든 지 30일 뒤 만료된다([Render 무료 안내](https://render.com/docs/free)) |
| Google Cloud 무료 VM | 0원 | 미국 리전만, 메모리 1GB, 월 전송 1GB라 서버 안 빌드와 한국 사용자에게 부족하다([Google Cloud 무료 기능](https://docs.cloud.google.com/free)) |
| AWS Lightsail | 월 12달러(2GB) | 동작은 같지만 유료다. 나중에 옮길 때는 맨 아래 "유료 서버로 옮길 때"를 본다 |

| 주소 후보 | 비용 | 판단 |
| --- | --- | --- |
| **DuckDNS 서브도메인 (선택)** | 0원 | `duckdns.org`가 [Public Suffix List](https://publicsuffix.org/)에 올라 있어 Let's Encrypt 발급 한도가 서브도메인마다 따로 계산된다. 서버 IP가 바뀌어도 주소는 그대로라 Kakao 등록과 APK를 다시 할 필요가 없다 |
| 서버 IP 그대로(`https://1.2.3.4`) | 0원 | 쓰지 않는다. 일반 인증서를 받기 어렵고, 서버를 새로 만들면 IP가 바뀌어 Kakao 등록과 APK를 모두 다시 해야 한다 |
| 내 도메인 구입 | 연 1~2만 원대 | 정식 운영 때. 주소만 바꾸면 되며 방법은 "주소를 바꿀 때"에 있다 |

### 무료로 쓸 때 알아 둘 제약

- **카드 등록**: Oracle 가입에 카드가 필요하다. 본인 확인용 임시 승인이 걸렸다가 보통 3~5일 안에 취소되고, 실제 청구는 없다. 선불·가상·일회용 카드는 받지 않는다([Oracle 무료 FAQ](https://www.oracle.com/kr/cloud/free/faq.html)). 가입 뒤 **유료 계정(Pay As You Go)으로 업그레이드하지 않으면** 무료 한도를 넘는 자원은 만들어지지 않거나 멈춘다. 유료로 바꾼 계정은 다시 무료로 되돌릴 수 없다.
- **서울 리전 재고**: 무료 ARM 서버는 홈 리전에만 만들 수 있고, 홈 리전은 가입 뒤 바꿀 수 없다. 서울은 수요가 많아 "Out of host capacity(호스트 용량 부족)"로 생성이 실패할 수 있다. 이때는 몇 시간~며칠 뒤 다시 시도한다. **춘천은 고르지 않는다**(무료 ARM을 만들 수 없다는 보고가 있다).
- **유휴 회수**: 7일 동안 CPU(95백분위)·네트워크·메모리 사용률이 모두 20% 미만이면 Oracle이 유휴 서버로 보고 회수할 수 있다([Always Free 자원](https://docs.oracle.com/en-us/iaas/Content/FreeTier/resourceref.htm)). 체험용으로 가끔 쓰면 해당될 수 있다. 그래서 9단계에서 **백업을 PC로 내려받아 두고**, 서버가 사라져도 같은 주소로 30분 안에 다시 세우는 흐름을 준비한다.
- **보장 없음**: 무료 서버는 장애 대응·가용성 약속이 없다. 실제 간호사 데이터 운영이 아니라 체험·시연용으로 쓴다.

---

## 1단계. Oracle Cloud 가입과 서버 만들기

화면 메뉴 이름은 2026-12 기준이며 바뀔 수 있다. 아래 순서가 화면과 다르면 같은 뜻의 메뉴를 찾는다.

### 1-1. 가입

1. [Oracle Cloud Free Tier](https://www.oracle.com/kr/cloud/free/)에서 **무료로 시작하기**를 누른다.
2. 이메일 인증 → 이름·주소 입력 → 카드 확인을 진행한다.
3. **홈 리전(Home Region)** 에서 **South Korea Central (Seoul)** 을 고른다. 나중에 바꿀 수 없다.
4. 가입이 끝나면 30일 무료 체험 크레딧도 함께 생긴다. 이 크레딧으로 유료 자원을 만들지 않도록, 아래에서는 화면에 **Always Free-eligible(항상 무료 대상)** 표시가 있는 항목만 고른다.

### 1-2. 서버(인스턴스) 만들기

1. 콘솔 왼쪽 위 메뉴 → **Compute → Instances → Create instance**.
2. 이름: `nurseflow-1`.
3. **Image and shape → Edit**
   - Image: **Canonical Ubuntu 24.04** (ARM 모양을 고르면 aarch64 이미지가 자동으로 맞춰진다).
   - Shape: **Ampere → VM.Standard.A1.Flex**, **OCPU 1개, 메모리 6GB**. 무료 한도(2 OCPU·12GB) 안이고, 작게 잡을수록 재고 부족에 덜 걸린다. 재고가 있으면 2 OCPU·12GB로 해도 무료다.
4. **Networking**: 새 가상 네트워크(VCN)와 **공개 서브넷**을 만들고, **Assign a public IPv4 address**를 켠다.
5. **Add SSH keys**: **Generate a key pair for me** → **Save private key**로 키 파일(`ssh-key-….key`)을 내려받는다. 이 파일은 서버 열쇠다. 잃어버리면 서버에 접속할 수 없고, 남에게 보내면 안 된다. `C:\Users\<내 이름>\.ssh\nurseflow.key`로 옮겨 둔다.
6. Boot volume은 기본값(약 50GB, 무료 200GB 안)으로 두고 **Create**.
7. "Out of host capacity"가 나오면 1 OCPU·6GB인지 확인하고, 몇 시간 뒤 다시 Create를 누른다.
8. 상태가 **Running**이 되면 인스턴스 상세 화면의 **Public IP address**를 적어 둔다(아래 `<서버 IP>`).

### 1-3. 방화벽 열기 (Oracle 쪽)

Oracle은 기본으로 22번(SSH)만 열려 있다. 80(인증서 발급과 https 이동)과 443(HTTPS)을 연다.

1. 인스턴스 상세 → **Primary VNIC의 Subnet** 링크 → **Security Lists** → `Default Security List…` → **Add Ingress Rules**.
2. 규칙 2개를 추가한다.

| Source CIDR | IP Protocol | Destination Port Range |
| --- | --- | --- |
| `0.0.0.0/0` | TCP | `80` |
| `0.0.0.0/0` | TCP | `443` |

서버 안의 방화벽도 3단계에서 연다. **두 곳 모두** 열어야 접속된다.

## 2단계. 무료 주소 만들기 (DuckDNS)

1. [DuckDNS](https://www.duckdns.org/)에 GitHub나 Google 계정으로 로그인한다.
2. **sub domain** 칸에 원하는 이름(예: `nurseflow-demo`)을 넣고 **add domain**.
3. 만든 주소 옆 **current ip** 칸에 `<서버 IP>`를 넣고 **update ip**.
4. 화면 위쪽의 **token** 값을 적어 둔다(아래 `<DuckDNS 토큰>`). 이 토큰이 있으면 누구나 주소를 다른 IP로 돌릴 수 있으므로 비밀로 둔다.

이제 주소는 `<이름>.duckdns.org`다. 아래에서 `<도메인>`이라고 쓴 곳에 이 값을 넣는다(https:// 없이).

PC의 명령 프롬프트에서 `nslookup <도메인>`을 실행해 `<서버 IP>`가 나오는지 확인한다. **이게 나오기 전에는 5단계(기동)를 하지 않는다.** 인증서 발급이 실패하고, 여러 번 실패하면 한동안 발급이 막힌다.

## 3단계. 서버 접속과 필요한 프로그램 설치

### 3-1. 접속 (Windows PowerShell)

Windows 10 이후에는 `ssh`가 기본으로 들어 있다. PowerShell을 열고 키 파일 권한을 본인만 읽게 바꾼 뒤 접속한다(처음 한 번만).

```powershell
icacls $env:USERPROFILE\.ssh\nurseflow.key /inheritance:r /grant:r "$($env:USERNAME):R"
ssh -i $env:USERPROFILE\.ssh\nurseflow.key ubuntu@<서버 IP>
```

처음 접속할 때 `Are you sure you want to continue connecting`이 나오면 `yes`를 입력한다. 프롬프트가 `ubuntu@nurseflow-1:~$`로 바뀌면 서버 안이다. 아래 명령은 모두 이 창에 붙여 넣는다.

### 3-2. 설치

```bash
# 시스템 업데이트
sudo apt-get update && sudo apt-get -y upgrade

# 서버 안 방화벽에서 80·443 열기 (Oracle Ubuntu 이미지는 기본으로 막혀 있다)
sudo iptables -I INPUT -p tcp -m multiport --dports 80,443 -j ACCEPT
sudo netfilter-persistent save   # "command not found"가 나오면: sudo apt-get install -y iptables-persistent 후 다시 실행

# 빌드 중 메모리 부족을 막는 2GB 스왑
sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab

# Docker 설치(공식 설치 스크립트, ARM 서버도 같다)
curl -fsSL https://get.docker.com | sudo sh

# 서버 시간대를 한국으로(백업 시각 기준)
sudo timedatectl set-timezone Asia/Seoul
```

### 3-3. 서버 IP가 바뀌어도 주소가 따라가게 하기

서버를 새로 만들거나 IP가 바뀌어도 DuckDNS 주소가 자동으로 새 IP를 가리키도록 5분마다 갱신한다. `<이름>`은 `.duckdns.org`를 뺀 앞부분이다.

```bash
echo '*/5 * * * * root curl -fsS "https://www.duckdns.org/update?domains=<이름>&token=<DuckDNS 토큰>&ip=" >/dev/null 2>&1' | sudo tee /etc/cron.d/duckdns >/dev/null
sudo chmod 600 /etc/cron.d/duckdns
curl -fsS "https://www.duckdns.org/update?domains=<이름>&token=<DuckDNS 토큰>&ip="; echo
```

마지막 줄의 결과가 `OK`면 된다. `KO`면 이름이나 토큰이 틀렸다.

### 3-4. 소스 내려받기

저장소가 비공개라면 GitHub에서 읽기 전용 토큰을 만든다: GitHub → Settings → Developer settings → **Fine-grained tokens** → Generate. Repository access는 `NurseFlow`만, Permissions는 **Contents: Read-only**. 아래 명령에서 비밀번호를 물으면 이 토큰을 붙여 넣는다.

```bash
sudo mkdir -p /srv && sudo chown $USER /srv && cd /srv
git clone https://github.com/gerrmang/NurseFlow.git nurseflow
cd /srv/nurseflow
git checkout dev     # deploy/ 폴더가 main에 릴리스되기 전까지는 dev. 릴리스 뒤에는 main
```

## 4단계. 환경변수 넣기

```bash
cd /srv/nurseflow/deploy
cp .env.example .env
chmod 600 .env
openssl rand -base64 48     # 출력된 한 줄을 복사해 둔다(세션 서명 키)
nano .env
```

`nano` 편집기에서 다음 값을 채운다. 저장은 `Ctrl+O` → `Enter`, 나가기는 `Ctrl+X`.

| 항목 | 넣을 값 | 어디서 찾나 |
| --- | --- | --- |
| `NURSEFLOW_DOMAIN` | `<도메인>` (예: `nurseflow-demo.duckdns.org`, https:// 없이) | 2단계 |
| `NURSEFLOW_SESSION_SECRET` | 위 `openssl` 출력 한 줄 | 방금 생성 |
| `NURSEFLOW_KAKAO_AUDIENCES` | 네이티브 앱 키 | Kakao Developers → 앱 → 플랫폼 키 → 네이티브 앱 키 |
| `NURSEFLOW_KAKAO_REST_API_KEY` | REST API 키 | Kakao Developers → 앱 → 플랫폼 키 → REST API 키 |
| `NURSEFLOW_KAKAO_CLIENT_SECRET` | 클라이언트 시크릿(켠 경우만) | 같은 REST API 키 화면 |
| `NURSEFLOW_HOSPITAL_API_KEY` | 공공데이터포털 인증키(선택, 무료) | data.go.kr 마이페이지. 없으면 공휴일만 직접 입력하면 된다 |

나머지는 비워 두거나 그대로 둔다. 콜백 주소(`https://<도메인>/auth/kakao/callback`)와 허용 출처(`https://<도메인>`)는 도메인 값으로 자동 설정된다. `NURSEFLOW_INVITE_LINK_BASE`는 APK 체험 단계에서는 **비워 둔다**(현재 앱은 https 초대 링크를 열지 못하고 `nurseflow://invite` 링크만 연다).

`.env`에는 비밀값이 들어 있으므로 화면 공유·캡처·메신저로 보내지 않는다. 서버를 다시 만들 때를 대비해 `.env` 내용은 PC의 비밀번호 관리자 같은 안전한 곳에 따로 적어 둔다(세션 서명 키가 같아야 다시 세운 뒤에도 기존 로그인이 유지된다).

## 5단계. 기동

```bash
cd /srv/nurseflow/deploy
sudo docker compose up -d --build
```

처음에는 서버·웹 빌드로 10~20분 걸린다(1 OCPU ARM 기준, 실측 아님). 끝나면 상태를 확인한다.

```bash
sudo docker compose ps                      # backend, web 둘 다 Up 이면 정상
sudo docker compose logs --tail 50 backend   # 마지막에 "Started NurseFlowBackendApplicationKt" 가 보이면 정상
sudo docker compose logs --tail 50 web       # 인증서 오류가 있는지 확인
```

컨테이너는 서버가 재부팅돼도 자동으로 다시 켜진다(`restart: unless-stopped`).

## 6단계. Kakao Developers 등록

[Kakao Developers](https://developers.kakao.com/) → 내 애플리케이션 → NurseFlow 앱에서 다음을 확인·추가한다. Kakao 앱 등록은 무료다. 메뉴 이름은 2025-12 콘솔 개편 기준이며 바뀔 수 있다([카카오 앱 키 개편 안내](https://developers.kakao.com/docs/latest/ko/getting-started/app-key-migration)).

1. **웹 로그인**: 앱 → 플랫폼 키 → **REST API 키** → 카카오 로그인 리다이렉트 URI에 `https://<도메인>/auth/kakao/callback`을 **정확히** 추가한다(끝의 `/` 없이). 예: `https://nurseflow-demo.duckdns.org/auth/kakao/callback`.
2. **Android 로그인**: 앱 → 플랫폼 키 → **네이티브 앱 키** → Android 앱 정보에 패키지명 `com.nurseflow.app`과 **키 해시**를 등록한다. 키 해시는 APK에 서명한 키마다 다르다(7단계에서 확인). Android 로그인은 서버 주소와 상관없으므로 DuckDNS 주소를 따로 등록할 곳은 없다.
3. **카카오 로그인 활성화와 OpenID Connect**: 카카오 로그인이 켜져 있고 OpenID Connect가 '사용함'인지 확인한다. 서버는 Kakao의 ID 토큰으로 로그인을 검증하므로 OpenID Connect가 꺼져 있으면 로그인이 실패한다.
4. 개발 단계 앱이면 체험할 사람의 Kakao 계정을 **팀원(테스터)** 으로 추가해야 로그인할 수 있는 경우가 있다.

> 확인하지 못한 부분: Kakao가 `duckdns.org` 같은 무료 서브도메인을 리다이렉트 URI로 받는지 실제 등록으로 확인하지 않았다. 공식 문서에 무료 서브도메인을 막는다는 내용은 없다. 등록이 거절되면 문서 맨 아래 "주소를 바꿀 때"를 따라 다른 주소로 옮긴다.

## 7단계. 체험용 APK 만들기

APK 안에는 서버 주소가 빌드할 때 들어간다. 그래서 주소를 DuckDNS처럼 **바뀌지 않는 이름**으로 정해 두는 것이 중요하다. 두 가지 방법이 있다.

### 방법 A. 내 PC에서 debug APK 만들기 (지금 바로 가능)

체험에는 **debug APK**를 쓴다. 서명 설정이 없는 release 빌드는 설치되지 않고, 앱 안의 초대 발급도 debug에서만 열려 있기 때문이다. debug APK도 아래 설정이면 서버에 HTTPS로 접속한다.

1. 저장소의 `android/local.properties` 파일(없으면 새로 만든다. Git에 올라가지 않는다)에 두 줄을 넣는다.

   ```properties
   kakao.nativeAppKey=<네이티브 앱 키>
   nurseflow.apiBaseUrl=https://<도메인>/
   ```

2. 이 PC의 debug 키 해시를 확인해 6단계 2번에 등록한다. Windows PowerShell 예(비밀번호는 `android`):

   ```powershell
   keytool -exportcert -alias androiddebugkey -keystore $env:USERPROFILE\.android\debug.keystore -storepass android | openssl sha1 -binary | openssl base64
   ```

   `keytool`은 Android Studio의 `jbr\bin` 폴더에 있고, `openssl`은 Git for Windows에 함께 설치된다. 명령이 어렵다면 앱의 Kakao 로그인 실패 화면에 나오는 키 해시 안내를 따라도 된다.

3. `android/` 폴더에서 빌드한다.

   ```powershell
   ./gradlew.bat :app:assembleDebug
   ```

   결과물: `android/app/build/outputs/apk/debug/app-debug.apk`. 이 파일을 체험할 사람의 휴대폰에 보내 설치한다(출처를 알 수 없는 앱 설치 허용 필요). 같은 PC에서 만든 APK는 서명이 같아 키 해시를 한 번만 등록하면 된다.

### 방법 B. GitHub Actions로 release APK 만들기 (PR 130 병합 뒤)

`.github/workflows/android-release.yml`(PR 130)이 병합되면 GitHub이 서명된 release APK를 만들어 Release에 올린다. GitHub Free 계정의 무료 Actions 시간 안에서 돈다.

1. GitHub 저장소 → **Settings → Secrets and variables → Actions → Variables** 탭 → **New repository variable**.
2. 이름 `NURSEFLOW_RELEASE_API_BASE_URL`, 값 `https://<도메인>/`(끝의 `/` 포함, 반드시 https).
3. 서명 키와 Kakao 키 Secrets는 `android/README.md`의 "릴리스 APK 배포"를 따른다.
4. 실행 요약에 나오는 **릴리스 키 해시**를 6단계 2번에 추가 등록한다(debug 키 해시와 별개).

이 Variable이 없으면 release APK는 데모 모드로만 동작한다. 주소를 바꾸면 Variable을 고친 뒤 APK를 다시 만들어 배포해야 한다.

## 8단계. 검증

브라우저와 휴대폰에서 순서대로 확인한다.

1. `https://<도메인>` 접속 → 주소창 자물쇠(유효한 인증서)와 로그인 화면이 보인다.
2. `http://<도메인>`으로 접속하면 https로 바뀐다.
3. 웹에서 **카카오로 로그인** → 내 병동 화면. 새로고침해도 로그인이 유지된다.
4. 병원 검색(예: "서울") → 결과가 나온다 → 가상 병동을 만든다.
5. `https://<도메인>/wards`처럼 화면 주소에서 새로고침해도 404가 아니다.
6. 휴대폰 APK에서 Kakao 로그인 → 웹에서 만든 병동이 보인다.
7. 관리자 계정에서 앱으로 초대를 만들고 다른 Kakao 계정의 앱에서 `nurseflow://invite#token=…` 링크를 붙여 넣어 가입한다.
8. 근무 설정 → 희망 오프 → 자동 배치 → 공개 → 간호사 계정에서 공개 근무표 조회까지 한 바퀴 돈다.

실제 간호사 이름·연락처·휴가 사유는 넣지 않는다. 체험에는 가상 이름을 쓴다.

## 9단계. 백업 (무료 서버는 사라질 수 있다고 가정한다)

DB는 서버의 Docker 볼륨 안 H2 파일 하나다. 백업 스크립트는 서버(backend)만 몇 초~30초 멈추고 DB 파일을 압축한 뒤 다시 켠다. 실행 중에 파일을 그대로 복사하면 깨진 사본이 생길 수 있어서다. 그동안 웹 화면은 열려 있지만 저장·조회가 잠시 실패할 수 있으므로 새벽에 실행한다.

### 9-1. 서버 안 매일 백업

먼저 한 번 직접 실행해 본다.

```bash
sudo /srv/nurseflow/deploy/backup-h2.sh
ls -lh /srv/nurseflow/deploy/backups/
```

매일 새벽 4시(한국 시간)에 자동 실행:

```bash
echo '0 4 * * * root /srv/nurseflow/deploy/backup-h2.sh >> /var/log/nurseflow-backup.log 2>&1' | sudo tee /etc/cron.d/nurseflow-backup
```

백업은 `deploy/backups/`에 14일치를 남긴다(`KEEP_DAYS`로 변경).

### 9-2. PC로 내려받기 (주 1회 권장)

서버 안 백업은 서버가 회수되면 함께 사라진다. 그래서 가끔 PC로 내려받는다. PC의 PowerShell에서 실행한다.

```powershell
mkdir $env:USERPROFILE\nurseflow-backups -Force
ssh -i $env:USERPROFILE\.ssh\nurseflow.key ubuntu@<서버 IP> "sudo cp /srv/nurseflow/deploy/backups/`$(sudo ls -t /srv/nurseflow/deploy/backups | head -n1) /tmp/nurseflow-latest.tar.gz && sudo chown ubuntu /tmp/nurseflow-latest.tar.gz"
scp -i $env:USERPROFILE\.ssh\nurseflow.key ubuntu@<서버 IP>:/tmp/nurseflow-latest.tar.gz "$env:USERPROFILE\nurseflow-backups\nurseflow-h2-$(Get-Date -Format yyyyMMdd).tar.gz"
ssh -i $env:USERPROFILE\.ssh\nurseflow.key ubuntu@<서버 IP> "rm -f /tmp/nurseflow-latest.tar.gz"
```

백업 파일에는 사용자·근무표 데이터가 들어 있으므로 공유 폴더·메신저에 올리지 않는다.

선택: Oracle 콘솔의 인스턴스 → **Boot volume → Create manual backup**으로 서버 디스크 통째 백업을 만들 수 있다. 무료로 5개까지 보관된다. 다만 계정 문제로 회수되면 이것도 함께 쓸 수 없을 수 있으니 PC 백업을 기본으로 한다.

### 9-3. 같은 서버에서 복구

```bash
sudo /srv/nurseflow/deploy/restore-h2.sh /srv/nurseflow/deploy/backups/nurseflow-h2-<날짜>.tar.gz
```

스크립트는 서버를 멈추기 전에 백업 파일을 임시 폴더에 풀어 검사한다. 압축이 깨졌거나, `nurseflow.mv.db` 하나만 들어 있지 않거나, 파일이 비었거나, H2 DB 형식이 아니면 아무것도 바꾸지 않고 멈춘다. 검사를 통과하면 현재 DB를 한 번 더 백업하고, 기존 파일을 볼륨 안 `nurseflow.mv.db.pre-restore`로 옮긴 뒤 교체한다. 교체 중 실패하면 원래 DB를 되돌려 놓고, 어느 경우든 서버는 다시 켠다.

### 9-4. 서버가 사라졌을 때 새 서버에서 복구

주소가 DuckDNS라서 Kakao 등록과 APK는 **다시 할 필요가 없다**.

1. 1단계(1-2, 1-3)로 서버를 새로 만든다. 새 `<서버 IP>`를 적는다.
2. DuckDNS 화면에서 current ip를 새 IP로 바꾼다. `nslookup <도메인>`으로 확인한다.
3. 3단계 전부, 4단계(적어 둔 `.env` 내용을 그대로), 5단계를 한다.
4. PC의 백업 파일을 새 서버로 올리고 복구한다(PC PowerShell → 서버).

   ```powershell
   scp -i $env:USERPROFILE\.ssh\nurseflow.key "$env:USERPROFILE\nurseflow-backups\nurseflow-h2-<날짜>.tar.gz" ubuntu@<새 서버 IP>:/tmp/
   ```

   ```bash
   sudo /srv/nurseflow/deploy/restore-h2.sh /tmp/nurseflow-h2-<날짜>.tar.gz
   ```

5. 9-1의 매일 백업 cron을 다시 건다. 8단계로 확인한다.

## 새 버전으로 업데이트

```bash
cd /srv/nurseflow
sudo deploy/backup-h2.sh            # 업데이트 전 백업
git pull
cd deploy && sudo docker compose up -d --build
```

DB 구조가 바뀌는 업데이트는 PR의 배포 영향·되돌리기 항목을 먼저 읽는다. 되돌릴 때는 이전 커밋으로 `git checkout` 한 뒤 다시 `up -d --build`하고, 필요하면 업데이트 직전 백업으로 복구한다.

## 문제가 생겼을 때

| 증상 | 확인할 것 |
| --- | --- |
| 서버 생성이 "Out of host capacity"로 실패 | 서울 재고 부족이다. 1 OCPU·6GB로 줄이고 몇 시간~며칠 뒤 다시 시도한다 |
| 사이트가 안 열림 | `nslookup <도메인>`이 서버 IP인지, Oracle Security List에 80·443이 있는지, 3-2의 `iptables` 명령을 했는지, `sudo docker compose ps` |
| 인증서 오류 | DNS 반영 전에 기동했을 수 있다. DNS 확인 후 `sudo docker compose restart web` |
| 웹 로그인에서 KOE006 | Kakao 리다이렉트 URI가 `https://<도메인>/auth/kakao/callback`과 글자 하나까지 같은지 |
| 로그인 후 "서비스 준비 중"류 오류(503) | `.env`의 Kakao 키가 비었는지. 고친 뒤 `sudo docker compose up -d` |
| 앱 로그인 실패 | 네이티브 앱 키, 패키지명, 이 APK 서명의 키 해시 등록 여부. `NURSEFLOW_KAKAO_AUDIENCES`에 네이티브 앱 키가 있는지 |
| 앱이 서버에 연결되지 않음 | APK를 만들 때 넣은 주소(`nurseflow.apiBaseUrl` 또는 `NURSEFLOW_RELEASE_API_BASE_URL`)가 `https://<도메인>/`인지 |
| 빌드 중 멈춤·종료 | 메모리 부족. 3-2 스왑을 했는지 `free -h`로 확인 |
| 서버가 갑자기 꺼짐·사라짐 | Oracle 유휴 회수일 수 있다. 콘솔에서 인스턴스 상태를 보고, 꺼져 있으면 **Start**, 없으면 9-4로 새로 세운다 |
| SSH 접속이 "UNPROTECTED PRIVATE KEY FILE"로 거부 | 3-1의 `icacls` 명령을 다시 실행한다 |
| 서버 로그 보기 | `sudo docker compose logs --tail 200 backend` |

주의: `docker compose down -v`는 **DB를 지운다**. 멈출 때는 `sudo docker compose stop` 또는 `down`(뒤에 `-v` 없이)만 쓴다. Oracle 콘솔의 **Terminate**도 서버와 디스크를 지운다. 멈출 때는 **Stop**을 쓴다.

## 주소를 바꿀 때 (DuckDNS → 내 도메인 등)

DB는 그대로 두고 다음 네 곳만 바꾼다. 사용자는 한 번 다시 로그인해야 한다.

1. DNS: 새 도메인의 A 레코드를 `<서버 IP>`로 등록하고 `nslookup`으로 확인한다.
2. 서버 `.env`의 `NURSEFLOW_DOMAIN`을 새 도메인으로 바꾸고 `sudo docker compose up -d`(새 인증서는 자동 발급).
3. Kakao 리다이렉트 URI에 `https://<새 도메인>/auth/kakao/callback`을 추가한다.
4. APK를 새 주소로 다시 만들어 배포한다(7단계 방법 A의 `nurseflow.apiBaseUrl` 또는 방법 B의 Variable).

## 유료 서버로 옮길 때

AWS Lightsail(서울, 메모리 2GB 이상, 2026-12 기준 월 12달러, [요금표](https://aws.amazon.com/lightsail/pricing)) 같은 일반 Ubuntu 서버로 옮겨도 3단계 이후는 같다. 다른 점은 다음과 같다.

- 1단계 대신 해당 서비스에서 Ubuntu 24.04 서버를 만들고 고정 IP를 연결한다. 방화벽은 그 서비스 화면에서 80·443만 열면 되고, 3-2의 `iptables` 명령은 필요 없다.
- 데이터는 9-4와 같은 방법(백업 → 새 서버에서 복구)으로 옮긴다. 주소를 그대로 쓰면 DuckDNS의 IP만 바꾸면 된다.

## 이번 구성의 범위와 다음 단계

- DB는 H2 파일 그대로다. **PostgreSQL로 바꿀 때 달라지는 곳**: `deploy/docker-compose.yml`에 DB 컨테이너 추가와 backend의 `SPRING_DATASOURCE_URL`·계정 환경변수, 서버의 JDBC 드라이버·`schema.sql` 호환, 그리고 백업 스크립트(파일 복사 대신 `pg_dump`)다. 별도 작업으로 진행한다. PostgreSQL로 바꾸더라도 Render 같은 잠드는 무료 플랫폼은 무료 DB 만료(30일)와 1분 가까운 첫 응답 지연 때문에 APK 체험용으로는 권하지 않는다.
- 정식 배포용 release APK의 Play 스토어 등록, https 초대 링크를 앱에서 바로 여는 App Links는 이후 작업이다.
- Caddy 접근 로그는 일부러 꺼 두었다. Kakao 콜백 주소의 code·state가 로그에 남지 않게 하기 위해서다. 켜야 한다면 쿼리 문자열을 지우는 설정을 함께 넣는다.

## 확인 범위

이 안내서는 문서 변경만 담고 있으며, 실제 Oracle 가입·서버 생성·DuckDNS 등록·Kakao 등록은 하지 않았다. 다음은 공식 문서와 공개 자료로만 확인했고 실측하지 않았다.

- Oracle 서울 리전의 무료 ARM 재고 상황, 유휴 회수가 실제로 언제 일어나는지
- ARM(aarch64) 서버에서 `deploy/` 이미지 빌드 시간. 사용하는 기본 이미지(`eclipse-temurin:21`, `node:22-alpine`, `caddy:2-alpine`, `alpine:3`)는 모두 ARM용을 제공한다
- Oracle Ubuntu 이미지에서 3-2의 `iptables` 규칙과 Docker 포트 공개가 함께 동작하는지
- Kakao가 `duckdns.org` 서브도메인 리다이렉트 URI를 받는지
