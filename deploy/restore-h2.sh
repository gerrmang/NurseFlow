#!/usr/bin/env bash
# NurseFlow H2 DB 복구. 지금 DB를 백업 파일의 내용으로 바꾼다.
#
# 사용법:  sudo deploy/restore-h2.sh deploy/backups/nurseflow-h2-YYYYMMDD-HHMMSS.tar.gz
#
# 순서
#   1. 서버를 멈추기 전에 백업 파일을 임시 폴더에 풀어 검사한다.
#      (압축이 깨졌거나, nurseflow.mv.db 하나만 들어 있지 않거나, 파일이 비었거나, H2 DB 파일이 아니면 중단)
#      검사에 실패하면 현재 DB와 서버는 그대로다.
#   2. 현재 DB를 한 번 더 백업한다(backup-h2.sh).
#   3. 서버를 멈추고 현재 DB를 nurseflow.mv.db.pre-restore로 옮긴 뒤 검사한 파일로 바꾼다.
#      바꾸는 도중 실패하면 옮겨 둔 원래 DB를 되돌려 놓는다.
#   4. 서버를 다시 켠다(실패해도 항상 다시 켠다).
set -euo pipefail

if [ $# -ne 1 ] || [ ! -f "$1" ]; then
  echo "사용법: $0 <백업 파일 경로(.tar.gz)>" >&2
  exit 1
fi

DEPLOY_DIR="$(cd "$(dirname "$0")" && pwd)"
ARCHIVE="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
DB_FILE="nurseflow.mv.db"
cd "$DEPLOY_DIR"

VOLUME="$(docker volume ls -q --filter label=com.docker.compose.volume=nurseflow-data --filter label=com.docker.compose.project=nurseflow | head -n1)"
if [ -z "$VOLUME" ]; then
  echo "DB 볼륨(nurseflow-data)을 찾지 못했어요." >&2
  exit 1
fi

STAGE="$(mktemp -d)"
cleanup_stage() { rm -rf "$STAGE"; }
trap cleanup_stage EXIT

# 1. 서버를 건드리기 전에 백업 파일 검사
echo "백업 파일을 검사합니다: $(basename "$ARCHIVE")"
if ! docker run --rm \
  -v "$ARCHIVE":/restore.tar.gz:ro \
  -v "$STAGE":/stage \
  alpine:3 \
  sh -euc '
    members="$(tar tzf /restore.tar.gz)" || { echo "압축 파일이 깨졌어요."; exit 1; }
    if [ "$members" != "'"$DB_FILE"'" ]; then
      echo "백업 파일에는 '"$DB_FILE"' 하나만 들어 있어야 해요. 들어 있는 것: ${members:-(없음)}"
      exit 1
    fi
    tar xzf /restore.tar.gz -C /stage || { echo "압축을 풀지 못했어요."; exit 1; }
    f=/stage/'"$DB_FILE"'
    [ -f "$f" ] && [ ! -L "$f" ] || { echo "DB 파일이 일반 파일이 아니에요."; exit 1; }
    [ -s "$f" ] || { echo "DB 파일이 비어 있어요."; exit 1; }
    head -c 3 "$f" | grep -q "^H:2" || { echo "H2 DB 파일 형식이 아니에요."; exit 1; }
  ' >&2; then
  echo "검사에 실패해 복구하지 않았어요. 현재 DB와 서버는 그대로입니다." >&2
  exit 1
fi
echo "검사 통과 ($(du -h "$STAGE/$DB_FILE" | cut -f1))."

read -r -p "현재 DB를 '$(basename "$ARCHIVE")' 내용으로 바꿉니다. 계속할까요? (yes 입력) " ANSWER
[ "$ANSWER" = "yes" ] || { echo "취소했어요."; exit 1; }

# 2. 현재 DB 재백업
echo "복구 전 현재 DB를 먼저 백업합니다."
"$DEPLOY_DIR/backup-h2.sh"

# 3. 교체(실패하면 원래 DB를 되돌림). 서버는 무슨 일이 있어도 다시 켠다.
restart_backend() { docker compose start backend >/dev/null; }
trap 'restart_backend; cleanup_stage' EXIT

docker compose stop backend >/dev/null
docker run --rm \
  -v "$VOLUME":/data \
  -v "$STAGE":/stage:ro \
  alpine:3 \
  sh -euc '
    db=/data/'"$DB_FILE"'
    old="$db.pre-restore"
    rm -f "$old"
    [ -f "$db" ] && mv "$db" "$old"
    if cp /stage/'"$DB_FILE"' "$db.tmp" && mv "$db.tmp" "$db" && chown 10001 "$db"; then
      rm -f /data/*.trace.db
    else
      echo "교체에 실패해 원래 DB를 되돌립니다." >&2
      rm -f "$db.tmp" "$db"
      [ -f "$old" ] && mv "$old" "$db"
      exit 1
    fi
  '
echo "복구했어요. 1~2분 뒤 웹에서 로그인해 데이터를 확인해 주세요."
echo "복구 전 DB는 볼륨 안 $DB_FILE.pre-restore와 deploy/backups/의 최신 백업에 남아 있어요."
