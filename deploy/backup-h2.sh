#!/usr/bin/env bash
# NurseFlow H2 DB 일일 백업.
#
# H2 파일 DB는 서버가 실행 중일 때 파일을 복사하면 깨진 사본이 생길 수 있다.
# 그래서 서버(backend)만 잠깐 멈추고(보통 10~30초) DB 파일을 압축한 뒤 다시 켠다.
# 웹 화면(Caddy)은 계속 떠 있고, 그동안 API 호출만 잠시 실패한다. 새벽 시간에 실행한다.
#
# 사용법:  sudo deploy/backup-h2.sh            (deploy/ 폴더가 아닌 곳에서 실행해도 된다)
# 매일 실행: docs/runbooks/server-deploy.md 8단계의 cron 설정을 따른다.
#
# 환경변수(선택)
#   BACKUP_DIR      백업 파일을 둘 폴더. 기본: deploy/backups
#   KEEP_DAYS       보관 일수. 기본: 14
set -euo pipefail

DEPLOY_DIR="$(cd "$(dirname "$0")" && pwd)"
BACKUP_DIR="${BACKUP_DIR:-$DEPLOY_DIR/backups}"
KEEP_DAYS="${KEEP_DAYS:-14}"
STAMP="$(date +%Y%m%d-%H%M%S)"
TARGET="$BACKUP_DIR/nurseflow-h2-$STAMP.tar.gz"

cd "$DEPLOY_DIR"
mkdir -p "$BACKUP_DIR"
chmod 700 "$BACKUP_DIR"

VOLUME="$(docker volume ls -q --filter label=com.docker.compose.volume=nurseflow-data --filter label=com.docker.compose.project=nurseflow | head -n1)"
if [ -z "$VOLUME" ]; then
  echo "DB 볼륨(nurseflow-data)을 찾지 못했어요. 서버를 한 번 이상 실행했는지 확인해 주세요." >&2
  exit 1
fi

restart_backend() { docker compose start backend >/dev/null; }
trap restart_backend EXIT

echo "[$(date '+%F %T')] 서버를 잠시 멈추고 DB를 백업합니다."
docker compose stop backend >/dev/null

# 볼륨 안의 *.mv.db 파일만 압축한다(trace 로그 등은 제외).
docker run --rm \
  -v "$VOLUME":/data:ro \
  -v "$BACKUP_DIR":/backup \
  alpine:3 \
  sh -c "cd /data && ls *.mv.db >/dev/null 2>&1 && tar czf /backup/$(basename "$TARGET") *.mv.db"

restart_backend
trap - EXIT
chmod 600 "$TARGET"
echo "[$(date '+%F %T')] 백업 완료: $TARGET ($(du -h "$TARGET" | cut -f1))"

# 오래된 백업 정리
find "$BACKUP_DIR" -name 'nurseflow-h2-*.tar.gz' -type f -mtime +"$KEEP_DAYS" -print -delete
