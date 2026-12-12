# NurseFlow 서버·웹 배포 안내서 (서버 1대)

이 문서는 개발자가 아니어도 순서대로 따라 하면 NurseFlow 서버와 웹을 인터넷에 올리고, Android APK로 Kakao 로그인을 포함한 기능을 체험할 수 있게 쓴 안내서다. 명령은 그대로 복사해 붙여 넣으면 된다. `<꺾쇠>`로 된 부분만 자기 값으로 바꾼다.

## 전체 그림

```
휴대폰 APK ─┐
            ├─ https://<도메인> ─▶ [서버 1대]
웹 브라우저 ─┘                      ├─ Caddy: HTTPS 인증서 자동 발급, 웹 화면 제공
                                    │         /api/v1/* 요청은 아래 서버로 전달
                                    └─ NurseFlow 서버(Spring Boot) + H2 DB 파일
```

- 웹 화면과 API가 **같은 도메인**에 있어야 한다. 로그인 쿠키가 `SameSite=Strict`라 다른 도메인이면 웹 로그인이 유지되지 않는다.
- 배포 파일은 저장소의 `deploy/` 폴더에 있다.

| 파일 | 역할 |
| --- | --- |
| `deploy/docker-compose.yml` | 서버와 웹+Caddy 두 컨테이너를 함께 띄운다 |
| `deploy/Dockerfile.backend` | 서버 소스를 빌드해 실행 이미지를 만든다 |
| `deploy/Dockerfile.web` | 웹 소스를 빌드해 정적 파일을 Caddy 이미지에 넣는다 |
| `deploy/Caddyfile` | HTTPS, `/api/v1` 전달, 화면 새로고침 대응(SPA 폴백), 캐시 규칙 |
| `deploy/.env.example` | 환경변수 템플릿. 서버에서 `.env`로 복사해 값을 넣는다(Git에 올리지 않음) |
| `deploy/backup-h2.sh`, `deploy/restore-h2.sh` | DB 백업·복구 |

준비물: AWS 계정, 도메인 1개(가비아·Cloudflare·Route 53 등 어디서 사도 된다), Kakao Developers의 NurseFlow 앱, Android Studio가 설치된 PC.

---

## 1단계. 서버 만들기 (AWS Lightsail 서울)

1. [Lightsail 콘솔](https://lightsail.aws.amazon.com/)에서 **인스턴스 생성**을 누른다.
2. 위치: **서울(ap-northeast-2)**. 플랫폼: **Linux/Unix**. 블루프린트: **OS 전용 → Ubuntu 24.04 LTS**.
3. 요금제: **메모리 2GB 이상**을 고른다(2026-12 기준 월 12달러, [요금표](https://aws.amazon.com/lightsail/pricing)). 서버 안에서 소스를 빌드하므로 1GB 이하는 빌드 중 메모리가 부족할 수 있다.
4. 인스턴스 이름(예: `nurseflow-1`)을 정하고 생성한다.
5. 인스턴스의 **네트워킹** 탭에서
   - **고정 IP 생성** → 이 인스턴스에 연결한다. 이 IP를 적어 둔다(아래 `<서버 IP>`).
   - **IPv4 방화벽**에 규칙을 추가한다: `HTTPS / TCP 443`. 기본으로 있는 `SSH 22`, `HTTP 80`은 그대로 둔다(80은 인증서 발급과 https 이동에 필요).

> 무료로 해 보고 싶다면 Oracle Cloud Always Free의 Ubuntu VM도 같은 방법으로 쓸 수 있다. 이때는 Oracle 콘솔의 보안 목록과 서버의 `iptables` 양쪽에서 80·443을 열어야 한다.

## 2단계. 도메인 연결 (DNS)

도메인을 산 곳의 DNS 관리 화면에서 레코드 1개를 추가한다.

| 유형 | 이름(호스트) | 값 |
| --- | --- | --- |
| A | `@`(도메인 그대로 쓸 때) 또는 `app` 같은 하위 이름 | `<서버 IP>` |

예를 들어 `nurseflow.kr`을 사서 하위 이름 `app`을 쓰면 주소는 `app.nurseflow.kr`이 된다. 이 주소가 아래의 `<도메인>`이다.

반영은 보통 몇 분, 길면 몇 시간 걸린다. PC의 명령 프롬프트에서 `nslookup <도메인>`을 실행해 `<서버 IP>`가 나오면 된다. **이게 나오기 전에는 5단계(기동)를 하지 않는다.** 인증서 발급이 실패한다.

## 3단계. 서버에 필요한 프로그램 설치

Lightsail 인스턴스 화면의 **SSH를 사용하여 연결**(브라우저 터미널)을 누르고 아래를 차례로 붙여 넣는다.

```bash
# 시스템 업데이트
sudo apt-get update && sudo apt-get -y upgrade

# 빌드 중 메모리 부족을 막는 2GB 스왑
sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab

# Docker 설치(공식 설치 스크립트)
curl -fsSL https://get.docker.com | sudo sh

# 서버 시간대를 한국으로(백업 시각 기준)
sudo timedatectl set-timezone Asia/Seoul
```

소스 내려받기. 저장소가 비공개라면 GitHub에서 읽기 전용 토큰을 만든다: GitHub → Settings → Developer settings → **Fine-grained tokens** → Generate. Repository access는 `NurseFlow`만, Permissions는 **Contents: Read-only**. 아래 명령에서 비밀번호를 물으면 이 토큰을 붙여 넣는다.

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
| `NURSEFLOW_DOMAIN` | `<도메인>` (https:// 없이) | 2단계 |
| `NURSEFLOW_SESSION_SECRET` | 위 `openssl` 출력 한 줄 | 방금 생성 |
| `NURSEFLOW_KAKAO_AUDIENCES` | 네이티브 앱 키 | Kakao Developers → 앱 → 플랫폼 키 → 네이티브 앱 키 |
| `NURSEFLOW_KAKAO_REST_API_KEY` | REST API 키 | Kakao Developers → 앱 → 플랫폼 키 → REST API 키 |
| `NURSEFLOW_KAKAO_CLIENT_SECRET` | 클라이언트 시크릿(켠 경우만) | 같은 REST API 키 화면 |
| `NURSEFLOW_HOSPITAL_API_KEY` | 공공데이터포털 인증키(선택) | data.go.kr 마이페이지. 없으면 공휴일만 직접 입력하면 된다 |

나머지는 비워 두거나 그대로 둔다. 콜백 주소(`https://<도메인>/auth/kakao/callback`)와 허용 출처(`https://<도메인>`)는 도메인 값으로 자동 설정된다. `NURSEFLOW_INVITE_LINK_BASE`는 APK 체험 단계에서는 **비워 둔다**(현재 앱은 https 초대 링크를 열지 못하고 `nurseflow://invite` 링크만 연다).

`.env`에는 비밀값이 들어 있으므로 화면 공유·캡처·메신저로 보내지 않는다.

## 5단계. 기동

```bash
cd /srv/nurseflow/deploy
sudo docker compose up -d --build
```

처음에는 서버·웹 빌드로 5~15분 걸린다. 끝나면 상태를 확인한다.

```bash
sudo docker compose ps                      # backend, web 둘 다 Up 이면 정상
sudo docker compose logs --tail 50 backend   # 마지막에 "Started NurseFlowBackendApplicationKt" 가 보이면 정상
sudo docker compose logs --tail 50 web       # 인증서 오류가 있는지 확인
```

컨테이너는 서버가 재부팅돼도 자동으로 다시 켜진다(`restart: unless-stopped`).

## 6단계. Kakao Developers 등록

[Kakao Developers](https://developers.kakao.com/) → 내 애플리케이션 → NurseFlow 앱에서 다음을 확인·추가한다. 메뉴 이름은 2025-12 콘솔 개편 기준이며 바뀔 수 있다([카카오 앱 키 개편 안내](https://developers.kakao.com/docs/latest/ko/getting-started/app-key-migration)).

1. **웹 로그인**: 앱 → 플랫폼 키 → **REST API 키** → 카카오 로그인 리다이렉트 URI에 `https://<도메인>/auth/kakao/callback`을 **정확히** 추가한다(끝의 `/` 없이).
2. **Android 로그인**: 앱 → 플랫폼 키 → **네이티브 앱 키** → Android 앱 정보에 패키지명 `com.nurseflow.app`과 **키 해시**를 등록한다. 키 해시는 APK를 만드는 PC마다 다르다(7단계에서 확인).
3. **카카오 로그인 활성화와 OpenID Connect**: 카카오 로그인이 켜져 있고 OpenID Connect가 '사용함'인지 확인한다. 서버는 Kakao의 ID 토큰으로 로그인을 검증하므로 OpenID Connect가 꺼져 있으면 로그인이 실패한다.
4. 개발 단계 앱이면 체험할 사람의 Kakao 계정을 **팀원(테스터)** 으로 추가해야 로그인할 수 있는 경우가 있다.

## 7단계. 체험용 APK 만들기 (Android Studio가 있는 PC)

체험에는 **debug APK**를 쓴다. 현재 release 빌드는 서명 설정이 없어 설치되지 않고, 앱 안의 초대 발급도 막혀 있기 때문이다. debug APK도 아래 설정이면 운영 서버에 HTTPS로 접속한다.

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

## 9단계. 매일 DB 백업 걸기

DB는 서버의 Docker 볼륨 안 H2 파일 하나다. 백업 스크립트는 서버(backend)만 몇 초~30초 멈추고 DB 파일을 압축한 뒤 다시 켠다. 실행 중에 파일을 그대로 복사하면 깨진 사본이 생길 수 있어서다. 그동안 웹 화면은 열려 있지만 저장·조회가 잠시 실패할 수 있으므로 새벽에 실행한다.

먼저 한 번 직접 실행해 본다.

```bash
sudo /srv/nurseflow/deploy/backup-h2.sh
ls -lh /srv/nurseflow/deploy/backups/
```

매일 새벽 4시(한국 시간)에 자동 실행:

```bash
echo '0 4 * * * root /srv/nurseflow/deploy/backup-h2.sh >> /var/log/nurseflow-backup.log 2>&1' | sudo tee /etc/cron.d/nurseflow-backup
```

- 백업은 `deploy/backups/`에 14일치를 남긴다(`KEEP_DAYS`로 변경).
- 서버가 통째로 망가지는 경우에 대비해 Lightsail의 **자동 스냅샷**(인스턴스 → 스냅샷 → 자동 스냅샷 사용)도 켜 두거나, 가끔 백업 파일을 PC로 내려받는다. 백업 파일에는 사용자·근무표 데이터가 들어 있으므로 공유 폴더에 올리지 않는다.

복구:

```bash
sudo /srv/nurseflow/deploy/restore-h2.sh /srv/nurseflow/deploy/backups/nurseflow-h2-<날짜>.tar.gz
```

스크립트는 서버를 멈추기 전에 백업 파일을 임시 폴더에 풀어 검사한다. 압축이 깨졌거나, `nurseflow.mv.db` 하나만 들어 있지 않거나, 파일이 비었거나, H2 DB 형식이 아니면 아무것도 바꾸지 않고 멈춘다. 검사를 통과하면 현재 DB를 한 번 더 백업하고, 기존 파일을 볼륨 안 `nurseflow.mv.db.pre-restore`로 옮긴 뒤 교체한다. 교체 중 실패하면 원래 DB를 되돌려 놓고, 어느 경우든 서버는 다시 켠다.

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
| 사이트가 안 열림 | `nslookup <도메인>`이 서버 IP인지, Lightsail 방화벽에 80·443이 열렸는지, `sudo docker compose ps` |
| 인증서 오류 | DNS 반영 전에 기동했을 수 있다. DNS 확인 후 `sudo docker compose restart web` |
| 웹 로그인에서 KOE006 | Kakao 리다이렉트 URI가 `https://<도메인>/auth/kakao/callback`과 글자 하나까지 같은지 |
| 로그인 후 "서비스 준비 중"류 오류(503) | `.env`의 Kakao 키가 비었는지. 고친 뒤 `sudo docker compose up -d` |
| 앱 로그인 실패 | 네이티브 앱 키, 패키지명, 이 PC의 키 해시 등록 여부. `NURSEFLOW_KAKAO_AUDIENCES`에 네이티브 앱 키가 있는지 |
| 빌드 중 멈춤·종료 | 메모리 부족. 3단계 스왑을 했는지, 2GB 이상 요금제인지 |
| 서버 로그 보기 | `sudo docker compose logs --tail 200 backend` |

주의: `docker compose down -v`는 **DB를 지운다**. 멈출 때는 `sudo docker compose stop` 또는 `down`(뒤에 `-v` 없이)만 쓴다.

## 이번 구성의 범위와 다음 단계

- DB는 H2 파일 그대로다. **PostgreSQL로 바꿀 때 달라지는 곳**: `deploy/docker-compose.yml`에 DB 컨테이너 추가와 backend의 `SPRING_DATASOURCE_URL`·계정 환경변수, 서버의 JDBC 드라이버·`schema.sql` 호환, 그리고 백업 스크립트(파일 복사 대신 `pg_dump`)다. 별도 작업으로 진행한다.
- 정식 배포용 release APK(서명 키), https 초대 링크를 앱에서 바로 여는 App Links는 이후 작업이다.
- Caddy 접근 로그는 일부러 꺼 두었다. Kakao 콜백 주소의 code·state가 로그에 남지 않게 하기 위해서다. 켜야 한다면 쿼리 문자열을 지우는 설정을 함께 넣는다.
