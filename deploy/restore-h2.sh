#!/usr/bin/env bash
# NurseFlow H2 DB 복구. 지금 DB를 백업 파일의 내용으로 바꾼다.
#
# 사용법:  sudo deploy/restore-h2.sh deploy/backups/nurseflow-h2-YYYYMMDD-HHMMSS.tar.gz
#
# 복구 직전의 현재 DB도 자동으로 한 번 더 백업해 두므로, 잘못 복구해도 되돌릴 수 있다.
set -euo pipefail

if [ $# -ne 1 ] || [ ! -f "$1" ]; then
  echo "사용법: $0 <백업 파일 경로(.tar.gz)>" >&2
  exit 1
fi

DEPLOY_DIR="$(cd "$(dirname "$0")" && pwd)"
ARCHIVE="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
cd "$DEPLOY_DIR"

VOLUME="$(docker volume ls -q --filter label=com.docker.compose.volume=nurseflow-data --filter label=com.docker.compose.project=nurseflow | head -n1)"
if [ -z "$VOLUME" ]; then
  echo "DB 볼륨(nurseflow-data)을 찾지 못했어요." >&2
  exit 1
fi

read -r -p "현재 DB를 '$(basename "$ARCHIVE")' 내용으로 바꿉니다. 계속할까요? (yes 입력) " ANSWER
[ "$ANSWER" = "yes" ] || { echo "취소했어요."; exit 1; }

echo "복구 전 현재 DB를 먼저 백업합니다."
"$DEPLOY_DIR/backup-h2.sh"

docker compose stop backend >/dev/null
docker run --rm \
  -v "$VOLUME":/data \
  -v "$ARCHIVE":/restore.tar.gz:ro \
  alpine:3 \
  sh -c "rm -f /data/*.mv.db /data/*.trace.db && tar xzf /restore.tar.gz -C /data && chown -R 10001 /data"
docker compose start backend >/dev/null
echo "복구했어요. 1~2분 뒤 웹에서 로그인해 데이터를 확인해 주세요."
