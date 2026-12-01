# 최신 Figma 대비 웹·Android 디자인 조사

- 조사 시작: 2026-11-30, 문서 검증 완료: 2026-12-01 (KST)
- 기준: 원격 갱신 후 `dev` = `origin/dev` = `34af04a1abd84387a5a1251e3180cc5da20f0a68` (#79 포함).
- 작업 브랜치: `fix/figma-design-audit`, 같은 공유 worktree에서 `origin/dev`로부터 생성. 조사 완료 당시 제품 코드 변경은 없었으며, 이후 사용자 요청으로 §6의 구현을 시작했다. 커밋·푸시·PR 생성 없음.
- 원본: [NurseFlow 화면 페이지](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=7-221). 페이지 전체 메타데이터와 텍스트를 읽고, J·L의 개별 화면 70개를 아래 표로 대조했다. G·I, 개발 기준 보드, K 흐름도와 이전 화면의 참고 표기도 확인했다.
- 방법: Figma 레이어 구조·문구와 현재 라우트, Compose 진입점, 화면 컴포넌트, CSS·테마, API 호출을 정적으로 비교했다. J1·J5·J8·L3-1·L3-12는 상세 디자인 컨텍스트와 렌더 이미지도 확인했다. J7의 대형 컨텍스트는 메타데이터로 반환돼 구조 대조에만 사용했다.
- 한계: 웹 로그인 후 실화면·Android 기기/에뮬레이터를 실행하거나 픽셀 차이를 측정하지 않았다. 따라서 아래는 **정적 조사에서 확인한 누락·구조·표현 차이의 전체 목록**이다. 모든 해상도·상태의 시각 QA 완료나 픽셀 단위 전수 발견을 의미하지 않는다. 잘림·키보드·터치·스크롤·접근성의 실기기 판정은 남아 있다.

## 판정 기준

J 핵심 v2·L 상세 화면·K 흐름을 우선한다. G·I는 빠진 업무 규칙의 보조 근거다. 이전 B/F/E 화면을 새 J/L보다 우선하지 않는다. Figma의 2026-11-24 구현 현황과 `[API] 없음` 메모는 당시 기록이므로 현재 OpenAPI·호출 코드로 다시 판정했다. 예를 들어 A16/A18과 웹 B10b-2는 현재 구현돼 있다.

아래 D01~D44는 서로 다른 수정 단위 44개다. P2는 핵심 업무를 수행할 화면 누락, P3는 탐색·비교·입력의 실제 불편, P4는 시각·문구 차이다. 보안 결함이나 서버 규칙 우회가 발견됐다는 뜻은 아니다. 같은 문제의 여러 화면 반복은 한 건으로 묶었다. 플랫폼별 `없음`, `부분`, `다름`은 각각 진입 가능한 구현 부재, 일부 기능만 존재, 같은 기능의 표현·구조 불일치다.

## 1. 수정할 차이

근거 E01~E18은 §3에서 파일과 시작 줄로 연결한다. 프레임 ID는 §4의 원본 링크를 따른다.

| ID · 우선 | Figma 기준 | 웹 dev | Android dev | 수정 범위·근거 |
| --- | --- | --- | --- | --- |
| D01 · P3 | J4/J5 역할별 병동 홈 | 없음. 병동 이름은 공개 근무표로 연결 | 없음. 병동 카드도 공개 근무표 진입 | 간호사 다음 근무·이번 주·월 합계, 관리자 현재/다음 달 상태·할 일·오늘 근무 홈 추가. 개인 시간은 C03 별도. E01/E02 |
| D02 · P3 | J·K 공통 홈/근무표/신청/구성원/더보기 탐색 | 화면별 사이드바에 현재 메뉴만 있고 상호 이동 메뉴 없음. 구성원에는 공통 사이드바도 없음 | 실연동 화면에 하단 탭 없음. 각 기능에서 병동 목록으로 복귀 | 역할별 공통 shell·선택 탭·병동 전환 적용. 웹 설정 메뉴는 L3W 기준 포함. E01/E02/E05 |
| D03 · P3 | L1-5 소속 수에 따른 진입·최근 병동 재진입 | 일반 로그인은 항상 `/wards`, 최근 병동 기억 없음 | 세션에 묶인 selectedWardId만 보유, 로그인 때 병동 목록 | 0곳→시작 선택, 1곳→역할 홈, 여러 곳→선택, 최근 선택 복구. 계정 교체 시 다른 계정 선택값 재사용 금지. E01/E02/E16 |
| D04 · P3 | L2-6/L3-0 더보기 | 독립 화면·경로 없음 | 독립 화면·진입 없음 | 프로필·설정·승인 부재·병동 전환·로그아웃 등 모으기. 알림 설정·도움말의 계약은 C05. E01/E02 |
| D05 · P3 | J1/L1-2 로그인·초기 시작 | 소속 없음이 설명 카드+공통 기능 목록. 별도 선택 화면 아님 | 로그인 로고가 일반 Text, 내용 전체 중앙 정렬, 병동 만들기 추가 버튼. 초대 붙여넣기는 로그인 화면에 없음 | Android 브랜드/하단 48dp CTA/붙여넣기 진입 추가. 양쪽 시작 선택 카드를 디자인대로 분리. 웹 로그인은 이미 브랜드·분할 레이아웃이 있어 전면 미적용으로 분류하지 않음. E03/E04 |
| D06 · P4 | J1/J3/J8 및 L 공통 타이포 | 본문 system-ui 우선, Noto Sans KR은 후순위이고 폰트 배포 없음 | `Typography()` 기본값, Noto Sans KR 지정 없음 | 현재 J/L 컨텍스트의 20/28 제목, 16/24 섹션, 14/20 본문, 12/16 라벨, 11/14 캡션 적용. 오래된 기준 보드의 18/15/13 크기를 복사하지 않기. E04/E17 |
| D07 · P4 | 공통 AppBar/Field/Chip/Badge/Banner/Icon/NavItem | Brand·ShiftChip 외 화면별 HTML/CSS 조합, 공통 탐색·상태 부품 없음 | core/ui는 KakaoButton·NfError뿐. 실제 화면은 Material 기본 부품 | 실제 서버 화면용 공통 부품 마련. 시연 `NurseFlowApp.kt`의 비공개 부품이 적용됐다고 세지 않기. E04/E17 |
| D08 · P4 | J/L 색·ShiftChip·버튼 | danger는 #d1343a, 최신 Figma는 #c62828. success/soft 토큰 없음. 휴가 칩 실선(디자인은 점선). 로그인 문구 다름 | danger도 #d1343a, muted #6b7684(최신 #5f6b7a), brand/strong·success와 SOF 전용 토큰 없음. 실제 공개 근무는 색칩 없음. Kakao 버튼 52dp·문구 다름 | 최신 변수에 맞춰 색 역할·근무/휴가 테두리·48dp·문구 정리. Android 기본 Material error/onSurfaceVariant 등 역할 매핑도 필요. 기본 청록·캔버스 색은 이미 맞음. E03/E04/E06/E17 |
| D09 · P3 | J6/L2-4 개인·전체 달력 | 달력은 있으나 선택일 개인 상세에 함께 근무 인원·동료 연결 없음 | 월 달력 없이 날짜별 Card 목록만 제공 | Android 월 달력·선택일 카드·색 칩 구현, 웹도 개인 상세에서 동료 확인 경로 추가. E06 |
| D10 · P3 | L2-4 병동 전체 일별 근무 묶음 | 슬롯마다 이름/시각 반복, D/E/N별 인원·명단 묶음과 본인 강조 없음 | 근무 묶음은 있지만 문자열 명단, 색칩·본인 강조 없음 | 시각+인원 헤더, 이름칩, 본인 강조. 선임 ★는 C03의 공개 API 보강 검토. E06 |
| D11 · P4 | J6 월 이동·오늘·상태 표기 | 선택 상태는 있으나 오늘 전용 표시가 없음, 모드 문구 `본인` | 이전/다음 TextButton, 달력 자체 없음 | 오늘 테두리/선택 구분·`내 근무` 문구·월 헤더 적용. Android는 D09와 함께. E06 |
| D12 · P3 | L1-3→L1-4 병원 검색/병동 생성 2단계 | 검색 결과와 병동 정보가 한 화면에 동시 노출 | 단계는 있으나 기본 Material 형태·20dp 여백 | 웹을 검색→이름 단계로, Android AppBar·필드·카드·하단 CTA 정렬. 병원 직접 등록은 C01. E03/E11 |
| D13 · P3 | L1-5 병동 선택 카드 | 역할 배지와 여러 기능 링크가 카드에 함께 있음 | 여러 기능 버튼이 카드에 함께 있음 | 병동 선택 자체를 주행동으로 하고 내부 기능은 역할 홈/탭으로 이동. 카드의 인원·초안/공개 상태는 필요한 데이터만 계약 보강. E01/E02 |
| D14 · P3 | L1-6/7/8 초대 만들기→공유→목록 | 같은 페이지 안 폼·링크·목록. 대기/지난 초대 묶음·수신 화면 미리보기 없음 | 발급·공유 AlertDialog, 목록은 상태별 묶음 아님 | 독립 화면 또는 디자인과 같은 시트, 대기/지난 초대, 공유 미리보기, 구성원 초대 탭 연결. 링크 재열람은 C02. E10 |
| D15 · P4 | J3 가입 확인 / L1-1 오류 | 업무 상태 분기는 있으나 요약·입력·오류가 페이지별 카드 | 요약 Text·입사 연월 OutlinedTextField·취소 버튼 | AppBar·병원/병동/역할/만료 요약·고정 CTA·상태별 아이콘/카드 적용. 로그인 전 상세는 C02. E03/E10 |
| D16 · P2 | L2-7 내 정보 | 화면·my-profile 소비 없음 | 화면·my-profile 소비 없음 | 본인 입사 연월 수정·관리자 확인 대기·팀/형태/선임 읽기 전용 정보 추가. 병동 나가기는 C05. E01/E02/E18 |
| D17 · P3 | J8 구성원 팀·간호사/초대/권한 | 팀·간호사/구성원 2탭, 초대는 별도 페이지 | 팀·간호사/구성원 2개 TextButton, 초대는 별도 진입 | 3탭+공통 헤더로 통합하고 기존 권한 가드 유지. E05/E10 |
| D18 · P3 | J8 팀별 간호사 행 | 이름 검색·팀 묶음·선임 표식·계정 배지 있음. 행 부제는 팀/순서/단계/활성 상태이며 직급·형태·경력 확인 배지는 없음 | 검색 없이 팀 편집·정렬·간호사 이름 버튼이 한 화면에 섞임 | 직급·근무 형태·미가입·확인 필요 배지, 선임 표식·팀 요약·순서 편집 분리. E05 |
| D19 · P3 | J9 상세의 ①소속~⑤이력 | 소속·경력·선임은 있으나 근무 형태는 설정 페이지로 별도 링크 | 같은 업무가 긴 텍스트·버튼 목록, 근무 형태는 별도 설정 | 단계별 카드와 공통 Field, 상세 안 근무 형태 선택·Night 순환 진입, 이력 펼치기. 읽기 전용 병원 입사 연월 보존. E05/E07 |
| D20 · P3 | L6-1 등록 후 초대까지 | 등록 폼에 이름·팀 선택은 있음. 형태·선임·이 기록 초대 생성은 별도 작업/일반 초대 관리 링크 | 등록 AlertDialog는 이름/자격/활성 중심 | 부족한 팀·형태·선임 선택과 등록한 기록의 초대 생성 경로 연결. 복합 저장 실패 시 재조회·부분 완료 안내 필요. E05/E10 |
| D21 · P3 | L6-2 팀·순서 편집 | 팀 안 드래그/위아래는 있음, 다른 팀 드래그 이동 없음 | 팀 안 드래그/위아래는 있음, 다른 팀 드래그 이동 없음 | 드래그 손잡이·독립 순서 편집·다른 팀 이동과 영향 확인. 기존 상세 팀 선택은 이미 존재. E05 |
| D22 · P2 | L6-3 편성 대상·시연 모드 관리 | eligibility를 읽어 시연 상태는 표시하지만 대상 목록·제외 사유·토글 없음 | 시연 여부 안내만 있고 대상 관리·토글 없음 | 대상/제외 목록·사유·시연 전환 화면 추가. 활성 상태 변경과 접근 권한 변경은 분리 유지. E05/E18 |
| D23 · P3 | L6-5 근무표 제외 확인 | 활성/비활성 변경의 일반 확인 문구 | 활성 편집/일반 확인 | 공개본 유지·병동 탈퇴 아님·영향 초안 배치 규모 안내를 확인 화면에 정리. `14칸→비워짐` 동작은 C06 먼저 확인. E05 |
| D24 · P2 | L3-1 설정 홈 | 준비 상태는 초안 화면에 일부 제공. 생성 직후 안내는 이미 구현된 구성원·근무 설정도 준비 중으로 표시 | 생성 직후 정적 안내에서 이미 가능한 근무 유형·필요 인원·휴가 입력을 곧 지원한다고 표시 | 잘못된 준비 중 문구/연결부터 수정. 지속 접근 가능한 설정 홈에서 서버 setup-readiness의 완료/기본값/누락/알림과 항목별 이동 제공. E03/E07/E11/E12 |
| D25 · P3 | L3-2/3 근무 유형 목록/편집 | 한 화면의 목록+상시 편집 폼 | 한 화면에 기본 폼·목록 | 근무별 시간/휴게/인정 요약, 비활성 접기·legacy 읽기 전용 배지, 편집 시트·고급 접기. 기능 자체는 양쪽 있음. E07 |
| D26 · P3 | L3-4 공통 변경 영향 확인 | 근무 유형에는 실제 preview·목록 있음. 다른 설정은 일반 확인/안내 | 근무 유형 preview가 별도 버튼·인라인 영역, 그 외 일반 확인 | preview 후 필요한 경우 확인 시트, 초안/공개본 영향 카드 공통화. 모든 설정에 preview API가 있는 것은 아니므로 C06 참고. E07/E08 |
| D27 · P2 | L3-5 근무 규칙 | consecutive-work-policy 편집 없음 | 같은 API 편집 없음 | 연속근무 상한 서버 GET/PUT·revision/412 처리 화면 추가, 항상 적용 규칙과 준비 중 규칙 분리. E07/E18 |
| D28 · P2 | I12/L5-4 OF·SOF 지정 | rest-days API 소비·날짜별 OF/SOF 지정 없음 | 동일 없음 | 간호사/날짜 단위 지정·해제·SOF 진단에서 바로 지정. 근무 배정 해제와 OF/SOF 저장은 서로 다른 동작. E07/E09/E18 |
| D29 · P2 | L3-8/L3W-3 Night·SOF·순환 | 전담 목표시간은 있음. 전담 인원/순환/최소 횟수/SOF 정책·기간 관리는 없음 | 같은 정책·전담 기간 관리 없음 | 이미 있는 night-policy·night-dedicated-terms 소비. 웹 기간 블록/패널, Android 월 목록/시트. B7c 웹 후속과 중복 작업 금지. E07/E08/E18 |
| D30 · P2 | L3-11 경력 기준·직급 | career-policy 조회와 기존 직급 선택만, 기준/직급 편집 없음 | 동일 | GET/PUT 편집 화면 추가. 선임을 입사 연월만으로 자동 결정하는 그림은 C04. E05/E18 |
| D31 · P2 | L3-12/13 팀 간 지원 허용 | 목록·추가·철회 화면과 API 소비 없음 | 동일 | 유효/해제 탭, 기간·대상팀·근무 선택, 철회 후 flaggedDraftCount 안내. E01/E02/E18 |
| D32 · P3 | L3W-1 필요 인원 기본값/예외 | 날짜·팀·근무 한 건씩 새 목록에 입력해 전체 교체. 기존 수요는 읽기 전용 | 동일 방식 | 평일/주말·공휴일 기본표→월 날짜 전개, 날짜 예외 달력·선임 포함 표식·수요/공급 요약. 기존 자격 소실 방지는 C06. E07 |
| D33 · P3 | L3-9/10 승인 부재 | 근무 설정 탭의 폼·목록, 자유 startsAt/endsAt 입력 | 날짜·시각 입력 중심 폼 | 월별 명단·VY/오전/오후 반차 선택·등록 시트. 겹치는 배치로 이동하는 CTA 추가. 서버 시간 계약을 임의의 반차 상수로 바꾸지 않기. E07 |
| D34 · P3 | L3W-2 달력·L3-7 시간 | 단일 월 달력+아래 편집 필드·분 단위 숫자 폼 | 단일 월 달력+인라인 입력·분 단위 폼 | 웹 연간 월 카드→월 달력+우측 패널, 모바일 선택일 시트. 사용자 입력은 시간/분 단위로 정리하고 wire 분 값 유지. C07의 목표 예시 복사 금지. E08 |
| D35 · P3 | L2-1/2 희망 날짜 복수 선택 | selected/date 문자열 하나, 재탭 해제·묶음 제출 없음. 승인 VY 표시/선택 차단 없음 | 날짜 하나, `[날짜]` Text 선택 표시. 신청 상태/VY가 달력에 표시되지 않음 | 다중 선택·점선·상태색·한도 안내, 예외 요청 시트. VY 조회 권한/응답은 C03. 최종 허용은 서버. E13 |
| D36 · P3 | L2-3 내 신청 내역 | 현재 월 신청 폼과 목록 동시 노출 | 같은 화면의 아래 목록 | 신청/내역 탭, 월별 내역 묶음·상태/입력주체·가능한 철회 행동 정리. 과거 월은 현재 월 선택으로 조회 가능하므로 미조회로 단정하지 않음. E13 |
| D37 · P3 | L4W-1 관리자 취합 | 표는 있지만 신청한 간호사만 나옴. 팀/경력순·신청수/한도·여유 인원·선택/일괄 확정·반려 없음 | 날짜별 신청 수 달력 대신 단건 신청 달력+필터+카드 | 웹 팀별 월표·다중 선택/일괄 판단, 모바일 날짜별 신청수/명단/판단 시트. 여유 인원은 참고 추정임을 표시하고 서버 필수 규칙과 구분. E13 |
| D38 · P3 | L4-2/3 판단·대리 입력 | 개별 확인은 있지만 해당일 초안 근무 표시 없음. `바로 확정` 없음 | 같은 차이, 기본 AlertDialog 사용 | 선택일 기존 배치 경고·초안 열기, 대리 복수 선택·바로 확정 옵션(생성 후 confirm 순차 처리), 실제 재검증 결과 안내. E13 |
| D39 · P3 | J7/L5W-2 웹 초안 주 격자 | 7열 날짜 달력 안에 슬롯 버튼. 간호사×날짜/팀 접기/환산열/충원행/공개본·초안 전환 없음 | 해당 없음: 모바일 기본은 L5-3 날짜 목록 | 웹 간호사×날짜 격자와 고정 이름열·팀순·가로스크롤·미충원/선임 표식, 공개/초안 전환. 현 API로 부족한 행 정보는 계약 확인 후 보강. E09 |
| D40 · P3 | L5W-2/3 진단·시간·경력 분포 | 진단은 수직 카드. 요약칩 필터·격자 해당 칸 이동/강조 없음. 전체 hour-diagnostics 시간 탭 없음(확정 시 부족자만 제공) | D42 포함 | 진단/시간/경력분포 패널, 전원 실제·환산·목표·잔여·초과·이월 표시, Night/SOF 행칩. 경력분포 점수는 A19 계약 필요. E09/E12/E18 |
| D41 · P3 | L5W-1/4/5 준비·후보·확정 | readiness는 미완료 항목만 Text, 항목별 설정 링크 없음. 후보패널은 있으나 검색/정렬/팀·선임·시간 정보 없음. 확정은 페이지 하단 카드/인라인 확인 | D42 포함 | 준비 목록 연결, 후보 검색·정보, 확정 모달. HARD 위반이면 체크 카드를 숨기는 디자인과 달리 현재도 체크박스는 보임(확정 차단은 이미 구현). E09/E12 |
| D42 · P2 | L5-1~6 Android 생성·검토·배치·확정 | 웹에는 해당 업무의 기반이 있음 | 실연동 화면·전용 ViewModel/진입 없음. demo 화면은 서버 미연동 | B10a 범위: 생성 진행/취소/결과·날짜별 충원·보기 전용 격자·칸 후보 시트·진단·시간·확인 공개. 웹 기능을 다시 미구현으로 세지 않기. E02/E09/E12 |
| D43 · P3 | L5-7/L5W-6 버전 기록·비교 | 화면/라우트 없음, 공개 완료에도 확인 기록 열기 없음 | 동일 없음 | A17/B11 선행 필요. 현재 A16 확인 기록 단건 API는 있으므로 그 부분은 독립 추가 가능. 과거 공개본 비교·변경 알림은 C05. E01/E02/E18 |
| D44 · P3/P4 | L7 공통 상태 | 로딩 문구·오류/권한 인라인 카드·notice가 화면별 구현, 0.5초 스켈레톤·5초 undo 없음 | 진행표시/문구·기본 대화상자, 같은 공통 상태 부품 없음 | 로딩/빈 상태/403/409·412/422·저장/토스트 공통화. 재조회 전 잠금·중복 쓰기 방지는 기존 구현을 보존. 충돌 편집자/시각·오프라인 캐시·로그인 후 복귀·undo는 C05/C06 참조. E04/E09/E13/E16 |

생성 관련 추가 대조(D02/D41): 웹에는 progress·취소·서버 결과별 문구가 이미 있다. 다만 L5-1의 다른 화면에서도 보이는 근무표 탭 진행 표시, L5-2의 상태별 결과 화면과 목적별 이동(미충원만 보기/빠진 설정으로 이동)은 없다. 이를 생성 API 자체의 미구현으로 세지 않고 공통 탐색/결과 표현 작업에 포함한다. L3-6 정책 화면도 별도 설정 화면 대신 취합 페이지에 섞여 있어, 정책 요약·마감 미리보기·단계 조절 UI를 D37/D44와 함께 분리한다.

## 2. 디자인과 서버·정책의 조정이 먼저 필요한 항목

이 항목은 디자인 누락으로 추적하되 클라이언트 그림만 그대로 구현하면 안 된다. 서버 규칙을 완화하거나 없는 데이터를 가상으로 채우지 않는다.

| ID | 기준·불일치 | 조치 |
| --- | --- | --- |
| C01 | L1-3의 병원 직접 등록/관리자 병합/병원별 병동 수는 현 공식 병원 검색·생성 계약에 없다. G의 공식 검색 기준과도 다르다 | 수동 병원 등록을 열지 말고 제품 결정 및 API 설계 먼저. 검색→선택 시각 개선은 D12에서 진행 가능 |
| C02 | J2는 로그인 전 병원/병동/남은 시간 표시지만 현재 preview는 인증 후다. L1-8은 대기 행에서 공유 화면 재진입을 그렸으나 토큰은 발급 직후 1회만 반환 | 공개 preview 계약을 별도 설계하거나 현재 익명 일반 안내 유지. 목록의 기존 토큰 복원 금지. 재발급/이 세션에 보유한 링크만 공유 |
| C03 | J4의 개인 환산/목표, J6 동료/부재 표시, L2-4 선임 ★·본인 강조, L2-1 VY 선택 차단에 필요한 정보가 현 공개 응답/클라이언트 소비에 모두 있지 않다. 현재 시간 진단은 관리자 전용 | 간호사에게 관리자 hour-diagnostics를 호출시키지 않기. 본인 안전 정보·공개 표시 전용 응답과 권한 범위를 먼저 합의. 배정 없는 날을 임의로 OF/VY로 표시하지 않기 |
| C04 | L3-11의 입사 연월로 선임 자동 판정과 `선임 최소 N` 표현은 현재 관리자 seniorEligible·수동 편성단계/팀 내 순서·양수 수요 선임 칸 규칙과 차이가 있다 | career-policy의 stageThresholdMonths를 선임 판정값으로 오용하지 않기. 현 서버 규칙을 설명하는 화면으로 수정하거나 별도 정책 결정 |
| C05 | L2-5 알림·읽음/푸시, L2-6 알림 설정, L2-7 병동 나가기, L2-8 교환 요청, L5 공개 이력/비교·알림 발송은 현재 계약에 없다. 도움말/개인정보 정책 목적지 역시 정해야 한다 | 알림/나가기/교환을 이번 디자인 작업의 가짜 동작으로 만들지 않기. A17/B11 및 후속 기능으로 추적. L2-8은 원본도 후순위 확장이라고 명시 |
| C06 | L3-4의 모든 설정 변경 preview, L6-5의 제외 시 기존 초안 배치 비우기 수량, L7-4 충돌 편집자·시각, 5초 undo는 현 화면/API만으로 동일하게 보장되지 않는다. 수요는 조회에 requiredQualifications가 없어 현재 전체 복원 불가 | 실제 서버가 알려 주는 영향만 표시. 공통 preview/감사 응답, 수요 원본 조회, revision을 지키는 되돌리기 설계 필요. 단순 CSS 수정과 분리 |
| C07 | Figma L3W-2 예시에는 근무일×8과 목표시간 불일치가 있다. L5W-3의 Night 연속 제한 사유·L3-5 일부 규칙은 미래 구상이다. L5W-1 캡션의 API 없음, L3-8 결정 16 미정은 현재 문서보다 오래됐다 | 숫자는 서버 target 응답, 사유는 실제 서버 진단 사용. 존재하지 않는 Night 상한을 추가하지 않기. 새 병동을 무조건 모두 미설정으로 그리지 말고 DEFAULT/WARNING/MISSING을 그대로 구분 |

## 3. 코드 근거

아래 줄은 비교 기준 커밋의 시작 지점이다. 웹/Android는 각각 실제 연결된 페이지·feature만 구현으로 셌다. `schema.gen.ts`에 타입이 있다는 사실만으로 화면이 있다고 세지 않았다.

| 근거 | 경로·진입점 |
| --- | --- |
| E01 | [웹 라우트](../web/src/App.tsx#L24), [병동 카드](../web/src/pages/WardsPage.tsx#L105) |
| E02 | [Android 실제 진입·demo 분리](../android/app/src/main/kotlin/com/nurseflow/app/ui/NurseFlowRoot.kt#L41), [병동 목록](../android/app/src/main/kotlin/com/nurseflow/app/feature/ward/WardListScreen.kt#L21) |
| E03 | [웹 로그인](../web/src/pages/LoginPage.tsx#L53), [생성 화면](../web/src/pages/WardCreatePage.tsx#L25), [가입 화면](../web/src/pages/JoinInvitePage.tsx#L1) |
| E04 | [Android 로그인](../android/app/src/main/kotlin/com/nurseflow/app/feature/auth/LoginScreen.kt#L41), [공통 UI](../android/app/src/main/kotlin/com/nurseflow/app/core/ui/Components.kt#L13) |
| E05 | [웹 구성원](../web/src/pages/StaffAdminPage.tsx#L49), [상세](../web/src/pages/StaffAdminPage.tsx#L167), [Android 구성원](../android/app/src/main/kotlin/com/nurseflow/app/feature/staff/StaffAdminScreen.kt#L81), [상세](../android/app/src/main/kotlin/com/nurseflow/app/feature/staff/StaffAdminScreen.kt#L206) |
| E06 | [웹 공개 근무표](../web/src/pages/PublishedRosterPage.tsx#L64), [월표 정렬](../web/src/pages/PublishedRosterPage.tsx#L107), [Android 날짜 목록](../android/app/src/main/kotlin/com/nurseflow/app/feature/roster/PublishedRosterScreen.kt#L59) |
| E07 | [웹 근무 설정](../web/src/pages/ScheduleSettingsPage.tsx#L51), [전체 교체 수요](../web/src/pages/ScheduleSettingsPage.tsx#L127), [Android 근무 설정](../android/app/src/main/kotlin/com/nurseflow/app/feature/schedule/ScheduleSettingsScreen.kt#L24) |
| E08 | [웹 휴일/시간](../web/src/pages/HolidaySettingsPage.tsx#L48), [Android 휴일/시간](../android/app/src/main/kotlin/com/nurseflow/app/feature/holiday/HolidaySettingsScreen.kt#L1) |
| E09 | [웹 초안 화면](../web/src/pages/DraftRosterPage.tsx#L40), [달력·후보](../web/src/pages/DraftRosterPage.tsx#L130), [소비 API](../web/src/draft/draftApi.ts#L132) |
| E10 | [웹 초대](../web/src/pages/InvitationAdminPage.tsx#L1), [Android 초대 목록/공유](../android/app/src/main/kotlin/com/nurseflow/app/feature/invite/admin/InvitationAdminScreen.kt#L46), [가입 요약](../android/app/src/main/kotlin/com/nurseflow/app/feature/invite/JoinInvitationScreen.kt#L104) |
| E11 | [Android 생성 단계](../android/app/src/main/kotlin/com/nurseflow/app/feature/ward/create/WardCreateScreen.kt#L34), [생성 직후 정적 안내](../android/app/src/main/kotlin/com/nurseflow/app/feature/ward/create/WardCreateScreen.kt#L172) |
| E12 | [준비 상태·진단·확정](../web/src/pages/DraftReviewPanel.tsx#L23), [HARD와 체크박스](../web/src/pages/DraftReviewPanel.tsx#L98) |
| E13 | [웹 희망 오프](../web/src/pages/OffRequestsPage.tsx#L50), [달력/취합 표](../web/src/offrequest/OffRequestViews.tsx#L7), [Android 희망 오프](../android/app/src/main/kotlin/com/nurseflow/app/feature/offrequest/OffRequestScreen.kt#L96) |
| E14 | [웹 신청 Store](../web/src/offrequest/OffRequestStore.ts#L34) — durable cache 없음 |
| E15 | [웹 공개 응답 소비](../web/src/api/publishedRosterApi.ts#L1), [Android 공개 조회](../android/app/src/main/kotlin/com/nurseflow/app/core/network/NurseFlowApi.kt#L24) |
| E16 | [로그인 후 목적지](../web/src/invite/callbackDestination.ts#L26), [세션·선택 수명](../android/app/src/main/kotlin/com/nurseflow/app/ui/NurseFlowRoot.kt#L49) |
| E17 | [웹 토큰·타이포·shift 스타일](../web/src/styles.css#L1), [Android 테마](../android/app/src/main/kotlin/com/nurseflow/app/ui/theme/NurseFlowTheme.kt#L41), [시연 전용 Chip](../android/app/src/main/kotlin/com/nurseflow/app/ui/NurseFlowApp.kt#L248) |
| E18 | [OpenAPI](openapi.yaml): career-policy 819, my-profile 1359, consecutive-work-policy 1837, support-allowances 2131, night-policy 2255, night-dedicated-terms 2328, hour-diagnostics 2817, rest-days 2883, setup-readiness 3193, generation-precheck 3225, confirmation-check 3373 부근. `rg`로 경로와 양쪽 소비 여부 교차 확인 |

## 4. 기준 화면 70개별 대조표

각 행의 D/C 번호를 수정 체크리스트로 사용한다. `부분`은 업무 기반이 있는 상태이며 시각 일치를 뜻하지 않는다. 웹 전용 프레임의 Android는 대응 모바일 프레임과 연결했다.

| 프레임 | 웹 | Android | 관련 차이/계약 |
| --- | --- | --- | --- |
| [J1 · 로그인](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=152-6311) | 부분 | 다름 | D05~D08 |
| [J2 · 초대 링크로 진입 (로그인 전)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=152-6328) | 부분·계약 차이 | 부분·계약 차이 | D15, C02 |
| [J3 · 초대 가입 확인 (로그인 후)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=152-6347) | 부분 | 부분 | D15 |
| [J4 · 병동 홈 · 간호사](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=154-6339) | 없음 | 없음 | D01~D03, C03 |
| [J5 · 병동 홈 · 관리자](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=154-6455) | 없음 | 없음 | D01~D03 |
| [J6 · 월간 근무표 · 간호사 내 근무](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=156-6408) | 부분 | 달력 없음 | D08~D11, C03 |
| [J7 · 월간 근무표 · 관리자 격자 (웹 1440)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=157-6462) | 격자 구조 다름 | L5-3 대응 없음 | D02, D28, D39~D42 |
| [J8 · 구성원 · 팀·간호사 목록](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=158-6710) | 부분 | 다름 | D17~D18 |
| [J9 · 구성원 · 간호사 상세 (스크롤 전체)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=158-6826) | 부분 | 부분 | D19, D29 |
| [L1-1 · 초대 오류 (만료·사용됨·취소)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=183-7217) | 업무 처리 있음·모양 다름 | 업무 처리 있음·모양 다름 | D15 |
| [L1-2 · 병동 시작 선택 (소속 없음)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=183-7245) | 목록 안 안내 | 목록 안 안내 | D03, D05 |
| [L1-3 · 병원 찾기 (병동 만들기 1/2)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=183-7293) | 같은 화면에 2단계 | 단계 있음·모양 다름 | D12, C01 |
| [L1-4 · 병동 만들기 (2/2)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=183-7331) | 같은 화면에 2단계 | 단계 있음·모양 다름 | D12 |
| [L1-5 · 병동 선택 (소속 2곳 이상)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=184-7269) | 다름 | 다름 | D03, D13 |
| [L1-6 · 초대 만들기 (관리자)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=184-7311) | 부분 | 대화상자 | D14 |
| [L1-7 · 초대 링크 공유](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=184-7353) | 부분 | 대화상자 | D14, C02 |
| [L1-8 · 초대 목록 (구성원 › 초대)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=184-7385) | 부분 | 부분 | D14, D17, C02 |
| [L2-1 · 희망 오프 신청 (간호사, 마감 전)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=185-7333) | 단일 선택 | 단일 선택·상태 표기 누락 | D35, C03 |
| [L2-2 · 예외 요청 시트 (마감 후)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=185-7523) | 인라인 폼 | 인라인 폼/확인 대화상자 | D35 |
| [L2-3 · 내 신청 내역](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=185-7557) | 현재 월 목록·같은 화면 | 현재 월 목록·같은 화면 | D36 |
| [L2-4 · 근무표 · 병동 전체 (간호사)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=185-7633) | 부분 | 날짜 목록 | D09~D11, C03 |
| [L2-5 · 알림](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=185-7743) | 없음 | 없음 | C05 |
| [L2-6 · 더보기 (간호사)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=187-7436) | 없음 | 없음 | D02, D16, C05 |
| [L2-7 · 내 정보 (간호사)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=187-7554) | 없음 | 없음 | D16, C05 |
| [L2-8 · 근무 교환 요청 (후순위 확장)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=187-7606) | 없음·후순위 | 없음·후순위 | C05 |
| [L3-0 · 더보기 (관리자)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=188-7505) | 없음 | 없음 | D02, D24, D43 |
| [L3-1 · 설정 홈 (준비 점검)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=188-7624) | 초안에서 일부 점검 | 생성 직후 정적 안내 | D24, D41 |
| [L3-2 · 근무 유형 목록](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=188-7689) | 부분 | 부분 | D25 |
| [L3-3 · 근무 유형 편집 시트](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=188-7733) | 상시 폼 | 상시 폼 | D25 |
| [L3-4 · 변경 영향 확인 (설정 공통)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=188-7787) | 근무 유형 preview 일부 | 근무 유형 preview 일부 | D26, C06 |
| [L3-5 · 근무 규칙](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=189-7611) | 없음 | 없음 | D27 |
| [L3-6 · 희망 오프 정책](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=189-7685) | 취합 안 숫자 폼 | 취합 안 숫자 폼 | D37~D38, D44 |
| [L3-7 · 기준 시간과 월 목표](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=189-7728) | 분 입력 폼 | 분 입력 폼 | D34 |
| [L3-8 · Night 전담 · SOF 정책](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=189-7769) | 시간 일부만 | 시간 일부만 | D29 |
| [L3-9 · 승인 부재 목록](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=189-7854) | 설정 탭 | 설정 내 목록 | D33 |
| [L3-10 · 승인 부재 등록 시트](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=189-7914) | 인라인 폼 | 인라인 폼 | D33 |
| [L3W-1 · 팀별 필요 인원 (웹)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=190-7688) | 날짜별 전체 교체 입력 | 대응 팀 카드 없음 | D32, C06 |
| [L3W-2 · 병동 달력 · 휴일 (웹)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=190-8709) | 한 달·인라인 편집 | 한 달·인라인 편집 | D34, C07 |
| [L3W-3 · Night 전담 순환 (웹)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=190-9990) | 없음 | 대응 월 목록 없음 | D29 |
| [L4W-1 · 희망 오프 취합 (웹)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=192-7809) | 표 일부·일괄 판단 없음 | L4-1 구조 다름 | D37~D38 |
| [L4-1 · 희망 오프 취합 (관리자 모바일)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=192-9187) | 모바일에도 표/목록 | 신청수 달력 없음 | D37 |
| [L4-2 · 신청 판단 시트](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=192-9366) | 인라인 확인 | 기본 대화상자 | D38 |
| [L4-3 · 대리 입력 (관리자)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=192-9400) | 단일 날짜·별도 확정 | 단일 날짜·별도 확정 | D35, D38 |
| [L5W-1 · 월 근무표 준비 점검 (웹)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=193-7949) | readiness·precheck 일부 | 대응 준비 화면 없음 | D24, D41~D42, C07 |
| [L5-1 · 자동 생성 진행](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=193-8829) | 인라인 진행/취소 | 없음 | D41~D42 |
| [L5-2 · 생성 결과 (상태별 문구)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=193-8847) | 상태명/진단 인라인 | 없음 | D41~D42 |
| [L5W-2 · 초안 검토 · 진단 패널 (웹)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=195-8012) | 달력+수직 카드 | 대응 검토 없음 | D39~D42 |
| [L5W-3 · 초안 검토 · 시간 탭 (웹)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=195-9119) | 시간 탭 없음 | 없음 | D40, D42 |
| [L5W-4 · 칸 배치 · 후보 목록 (웹)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=195-10205) | 후보 패널 일부 | 대응 시트 없음 | D28, D41~D42 |
| [L5W-5 · 확정 확인 다이얼로그 (웹)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=196-8781) | 업무 있음·인라인 | 대응 확정 없음 | D41~D42 |
| [L5W-6 · 버전 기록 · 비교 (웹)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=196-9631) | 없음 | 없음 | D43, C05 |
| [L5-3 · 초안 검토 (관리자 모바일)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=196-10746) | 웹 날짜 달력 | 없음 | D39, D42 |
| [L5-4 · 배치 시트 (모바일)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=196-10912) | 후보 패널 일부 | 없음 | D28, D41~D42 |
| [L5-5 · 확정 확인 (필수 위반 있음)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=196-10951) | 차단 있음·체크 노출 | 없음 | D41~D42 |
| [L5-6 · 공개 완료](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=196-10992) | 인라인 성공·링크 | 없음 | D41~D43, C05 |
| [L5-7 · 버전 기록 (모바일)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=196-11014) | 없음 | 없음 | D43, C05 |
| [L6-1 · 간호사 등록 (가입 전 기록)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=197-9162) | 등록 후 별도 설정 | 등록 후 별도 설정 | D20 |
| [L6-2 · 팀 · 순서 편집](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=197-9211) | 팀별 정렬 일부 | 팀별 정렬 일부 | D21, C06 |
| [L6-3 · 편성 대상 (월별)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=197-9276) | 시연 상태 표시 일부 | 시연 상태 표시 일부 | D22 |
| [L6-4 · 권한 (구성원 › 권한)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=197-9334) | 권한 업무 있음·구성원 탭 | 권한 업무 있음·구성원 탭 | D17 |
| [L6-5 · 근무표 제외 확인](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=197-9412) | 활성 상태 변경·일반 확인 | 활성 상태 변경·일반 확인 | D23, C06 |
| [L7-1 · 로딩 (스켈레톤)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=197-9434) | 문구·부분 진행표시 | 진행표시 | D44 |
| [L7-2 · 빈 화면 (공개 근무표 없음)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=197-9485) | 문구·카드 | 문구 | D44, C05 |
| [L7-3 · 오류 (네트워크 · 서버)](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=197-9533) | 업무별 오류 표시 | 업무별 오류 표시 | D44, C06 |
| [L7-4 · 동시 편집 차단 배너](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=197-9558) | 충돌 잠금/복구 있음·모양 다름 | 설정 잠금/복구 일부 | D44, C06 |
| [L7-5 · 권한 없음](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=197-9594) | 인라인 안내 | 인라인 안내 | D44 |
| [L7-6 · 토스트 · 스낵바](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=197-9610) | notice 위주·undo 없음 | notice 위주·undo 없음 | D44, C06 |
| [L3-11 · 경력 기준 · 직급](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=222-9310) | 조회만 | 조회만 | D30, C04 |
| [L3-12 · 팀 간 지원 허용](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=222-9361) | 없음 | 없음 | D31 |
| [L3-13 · 지원 허용 추가 시트](https://www.figma.com/design/9XoXJuRgo8SszWo1JTDwPp?node-id=222-9402) | 없음 | 없음 | D31 |

## 5. 수정 순서와 완료 조건

1. **공통 기반과 탐색:** D01~D08·D13·D24. 역할별 홈·공통 shell·실연동 공통 UI·타이포를 먼저 맞춘다. 로그인/가입·기존 API 권한은 보존한다.
2. **간호사 화면:** D09~D16·D35~D36. 공개 달력/일별 상세·내 정보·신청/내역을 적용한다. C02/C03/C05는 계약 합의분만 구현한다.
3. **구성원과 설정:** D17~D34·D37~D38. 특히 API가 이미 있는 D16/D22/D27~D31을 기능 작업으로 명시한다. 단순 스타일 PR에 숨기지 않는다.
4. **웹 편성 작업:** D39~D41. 기존 생성/후보/확정 Store를 유지하고 격자·진단·시간 탭·확정 모달을 적용한다. A19의 경력분포·진단과 중복 구현하지 않는다.
5. **Android 편성 및 이력:** D42는 B10a, D43은 A17/B11과 조율한다. Android와 웹은 원칙대로 PR을 나누며 지금 조사 브랜치를 공유 인계점으로 사용한다. 같은 작업을 다른 worktree에 복제하지 않는다.
6. **공통 상태/실화면 검증:** D44를 각 단계에 적용하고 360×800 Android/모바일 웹·1440×900 데스크톱에서 Figma와 나란히 확인한다. 로딩·빈 데이터·403·409/412·422·쓰기 응답 유실·공개 완료와 긴 명단/스크롤/키보드/글자 확대도 확인한다.

이 보고서의 제품 코드 변경은 0건이다. 검증 결과: 원격 dev SHA 일치, Figma 목록 70개 추출·대조, 라우트/진입점/CSS/Compose/API 정적 확인, `git diff --check` 성공. 문서 자체 검사는 D ID 44개/고유 44개, 프레임 70개, 계약 항목 7개, 깨진 로컬 링크·줄 번호 범위 오류 0개, 끝 공백 0줄로 통과했다. 제품 코드·설정이 바뀌지 않아 빌드·단위·E2E·기기 검사는 실행하지 않았다. 기존 work-status의 과거 성공을 이번 실행 결과로 사용하지 않는다.

API/DB/배포 변경 없음. 롤백은 이 조사 문서와 work-status의 이번 절만 제거하면 된다. 로컬 `nurseflow.mv.db`·`nurseflow.trace.db`는 보존했으며 읽거나 포함하지 않았다. GitHub 보호 설정·PR 리뷰·CI 강제 여부는 조사하지 않았다.

## 6. 구현 진행 (2026-12-01)

8차 실행 검증 결과는 [별도 보고서](figma-final-verification-2026-12-01.md)를 우선한다. 데스크톱 1440/1024 브라우저와 읽기 전용 Android 에뮬레이터를 실행했고, 웹 초안의 밀도/우측 진단·탭 정렬·이력 제목, Android 글꼴 축/흰 표면·구성원 목록/순서 편집 분리를 추가 보정했다. 웹 회귀 639개와 실제 Spring/H2 인수 8개, Android 단위 324개와 실제 에뮬레이터 화면 검사 22개가 통과했다. 전체 화면의 픽셀 일치 완료로 확대하지 않으며, 아래 각 행의 남은 작업과 C01~C07은 계속 추적한다.

§1~5는 `34af04a1` 조사 스냅샷이다. 아래는 이후 같은 브랜치의 미커밋 수정이며 **완료 체크가 아니라 적용 범위**다. 실화면 비교는 사용자의 요청대로 전체 수정 이후 실시한다.

| 조사 항목 | 이번 적용 | 남은 부분 |
| --- | --- | --- |
| D01~D04 | 웹·Android 역할 홈·공통 탐색·더보기 추가, 관리자 메뉴 분리, 검증된 소속에서 최근/단일 병동 자동 진입 | 홈 집계 보강, 모든 탭의 진행 표시, 지원하지 않는 알림/이력 |
| D05~D08 | 원본 메뉴/Android 로고, 양쪽 Noto Sans KR, 색/타이포·Android 48dp 로그인 CTA·초대 붙여넣기, 양쪽 휴가 칩 점선 | 전체 실연동 화면의 공통 AppBar/Field/Banner 전환, 모든 상태/선택 semantics, 시각 QA |
| D09~D11 | Android 월 달력·색칩·선택일 상세·오늘/월 경계, 웹 내 근무 문구 | 동료/본인 강조와 공개 응답 보강(C03), 모바일/기기 실제 레이아웃 확인 |
| D13/D16 | 병동명→홈 연결·양쪽 병동 카드 기능 버튼 정리, 양쪽 본인 입사 연월 조회/저장·팀 정보 표시 | 현 본인 API에 없는 형태/선임 정보, 병동 나가기 |
| D12 | 웹 병원 찾기/병동 정보 2단계 분리, 원본 아이콘·시간대/관리자 안내, 기존 uncertain 잠금 유지 | Android 생성 화면의 상세 시각 정리, 수동 병원 등록·병동 수 C01 |
| D14 일부 | 웹 대기 중/지난 초대 묶음·새 초대 입력 시트·철회/재발급 모달, Android 발급/공유 시트와 목록 묶음, 실제 만료·받는 사람 안내, 원본 시계/링크 아이콘 | 공통 헤더와 모든 화면의 통합, 공유 동작/기기 검증. 기존 링크 재열람 C02 유지 |
| D15 일부 | 양쪽 가입 단계/병동·역할·만료 요약·연월 선택·하단 동작, 상태별 오류 제목과 만료 원본 아이콘. 웹 네이티브 month 입력·Android 연월 선택기 사용 | 실제 브라우저/기기 크기별 헤더·하단/오류 시각 검증. 로그인 전 병동 정보는 C02의 현 인증 계약 유지 |
| D17~D23 일부 | 팀·간호사/초대/권한 이동 연결, Android 이름 검색, 양쪽 간호사 상세 근무 형태 조회·변경, 서버 직급/경력 확인 상태 표시·웹 변경 확인 모달. 등록 시 팀·형태·선임 선택→건별 저장/부분 완료 보존→받은 ID로 초대 대상 선택 연결. 웹 팀 카드 드롭·Android 명시 이동 모드의 팀 간 길게 누르기 드래그와 재검증 영향 확인 | 목록 형태 배지, 제외 영향의 실제 초안별 집계, 전체 시각/실제 터치 검증. 병원 입사 연월은 현 계약대로 본인 초대 수락 시 입력 |
| D22/D27~D31 | 양쪽 편성 대상·시연 모드, 규칙, Night/SOF 정책·기간, 경력 기준·직급, 팀 지원 허용·철회, 웹 격자/Android 설정 OF·SOF 지정/해제, 웹 간호사별 월 타임라인·등록 기간 기준 미지정 수, Android 연월 선택 | 서버에 없는 고정 전담 자리/근무 형태 자동 전환은 만들지 않음. SOF 진단에서 날짜 지정 연동, 상세 시각 검증 |
| D25~D26 일부 | 양쪽 근무 유형 목록·비활성 접기·원본 닫기 아이콘 편집 시트·변경 영향 확인, 웹 공통 저장/휴일/초대 확인 dialog | 시각·인정시간 고급 입력 배치, 나머지 구성원/정책 시트 전환, 포커스/실기기 시각 검증 |
| D32~D34 일부 | 양쪽 팀×근무 평일/휴일 기본값→새 수요 목록 채우기·날짜별 조정·별도 전체 교체 확인, 서버 휴일 우선순위 적용. 승인 부재 목록·종류별 건수·입력 시트. 웹 연간 달력/날짜 편집·동일 정책 revision 대조·최대 3개 병렬 조회. 양쪽 시간 증감/분 직접 입력·전담 null/0 구분 | 수요의 실제 편성 가능 인원 표시, 부재의 고정 오전/오후 정책은 서버 미정으로 실제 시각 입력 유지. 연간/모바일 달력의 전체 시각 QA |
| D35~D37 일부 | 양쪽 여러 날짜 선택·해제 및 관리자 선택 요청 일괄 확정/반려, 첫 실패 중단·결과 재조회. 간호사 신청/내역 탭·완료 뒤 내역 이동·웹 키보드 탭 전환 | 취합 표/팀 필터·날짜별 수, C03의 VY 안전 정보 |
| D38 일부 | 양쪽 대리 입력 후 바로 확정 옵션·명시 확인·건별 접수→권한 재확인→확정, 접수/확정 응답 확인 건수·첫 실패 중단·응답 유실 잠금. 웹 개별 판단 공통 모달 | 선택일 현재 배치 경고·초안 진단 이동, 상세 시각/기기 검증 |
| D24 | 양쪽 실제 setup-readiness 목록/상태/완료 수, 기존 생성 완료 안내의 잘못된 준비 중 문구 수정 | 미구현 설정 화면의 연결. 해당 항목은 상태만 표시하며 무관한 화면으로 이동시키지 않음 |
| D39~D41 일부 | 웹 간호사×날짜 격자·팀/순서/선임·충원행·미충원 필터·공개본 링크·시간표·OF/SOF·승인 VY/반차 표시/해당 월 설정 이동, 후보 검색, 확정 모달/필수 위반 시 승인 체크 숨김, A19a 원인→현재 칸 이동. ETag 없는 부재 목록은 직후 초안 재조회로 revision 대조. 일반/선임 미충원→현재 칸, 시간 부족/Night→해당 간호사 시간 필터와 전체 복귀 | 경력분포 계약, 후보 정보 보강, 실제 레이아웃/탐색 검증 |
| D42 일부 | Android 실제 관리자 초안 준비/생성·자동배치 진행/취소·날짜별 검토·서버 후보 검증/배치/해제·시간/Night·개별 확인 확정/유실 복구 화면 연결, 현재 배정 고정/해제·월/간호사를 유지한 휴식일 이동, 미충원→현재 칸·날짜 진단→날짜 보기·목표시간 미달→해당 간호사 시간 필터/부족순 정렬·음수 잔여 표시 | 화면/기기 검증, 서버 422 세부 진단 보강, 전체 UI 검증 |
| 나머지 | 이번 단위에서 완료로 처리하지 않음 | D17~23, D43~44 및 위 행의 남은 부분. C01~C07은 현 서버 권한/정책을 유지하며 후속 결정/계약 범위로 추적 |

추가 호출은 기존 my-profile, readiness, roster/생성 작업/배치/확정, hour/night 진단, rest-days 및 기존 정책·전담 기간·지원 허용/구성원 API다. 서버/OpenAPI/DB/배포 설정 변경은 없다. 응답에 없는 숫자·근무 상태를 임의로 채우지 않았고 간호사에게 관리자 시간 API를 호출시키지 않는다.

7차 전체 회귀는 웹 639 통과·7 건너뜀, API 타입/타입 검사/린트/빌드 성공. 마지막 응답 검증·전체 시간 보기 복귀 보강 뒤 관련 54개와 타입/린트/빌드를 재확인했다. Android 328개 중 324 통과·4 건너뜀 및 앱/계측 APK/Lint 성공(오류 0·경고 26·정보 7). 이 결과는 전체 Figma 일치·실제 기기 검증 완료를 뜻하지 않는다. 정확한 실행 명령·미검증·공유 인계는 [work-status](work-status.md)의 2026-12-01 구현 기록을 따른다.

자산 출처: 탐색·로고는 이 Figma의 Icon/home·calendar·schedule·users·menu와 J1 NurseFlowLogo, 글꼴은 [공식 Google Fonts Noto Sans KR](https://github.com/google/fonts/tree/main/ofl/notosanskr)이다. 양쪽에 OFL을 함께 저장했다. 임시 Figma 자산 URL을 런타임에서 사용하지 않는다.
