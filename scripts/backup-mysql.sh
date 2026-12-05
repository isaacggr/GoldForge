#!/usr/bin/env bash
# ==============================================================================
# Backup diário automatizado do MySQL (GoldForge Homelab / VPS)
# ==============================================================================
# Exemplo de agendamento no host (crontab -e) todos os dias às 02:30:
#   30 2 * * * /caminho/para/GoldForge/scripts/backup-mysql.sh >> /var/log/goldforge-backup.log 2>&1
#
# Variáveis opcionais no .env ou ambiente:
#   MYSQL_CONTAINER=goldforge-mysql
#   BACKUP_DIR=/caminho/para/GoldForge/backups
#   RETENTION_DAYS=14
#   RCLONE_REMOTE=gdrive:goldforge-backups   # Opcional: cópia off-site com rclone
# ==============================================================================

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

if [[ -f "${PROJECT_DIR}/.env" ]]; then
  set -a
  # shellcheck disable=SC1091
  source "${PROJECT_DIR}/.env"
  set +a
fi

CONTAINER="${MYSQL_CONTAINER:-goldforge-mysql}"
DB_NAME="${MYSQL_DATABASE:-${DB_NAME:-finance_db}}"
DB_USER_NAME="${MYSQL_USER:-${DB_USER:-root}}"
DB_PASS="${MYSQL_PASSWORD:-${DB_PASSWORD:-${MYSQL_ROOT_PASSWORD:-}}}"
BACKUP_DIR="${BACKUP_DIR:-${PROJECT_DIR}/backups}"
RETENTION_DAYS="${RETENTION_DAYS:-14}"

if [[ -z "${DB_PASS}" ]]; then
  echo "[ERRO] Senha do banco não encontrada no .env (MYSQL_PASSWORD / DB_PASSWORD)." >&2
  exit 1
fi

mkdir -p "${BACKUP_DIR}"
TIMESTAMP="$(date '+%Y-%m-%d_%H-%M-%S')"
OUT_FILE="${BACKUP_DIR}/goldforge_${DB_NAME}_${TIMESTAMP}.sql.gz"
TMP_FILE="${OUT_FILE}.tmp"

echo "[$(date '+%Y-%m-%d %H:%M:%S')] Iniciando backup do banco '${DB_NAME}' (container: ${CONTAINER})..."

docker exec -e "MYSQL_PWD=${DB_PASS}" "${CONTAINER}" \
  mysqldump \
    --single-transaction \
    --quick \
    --routines \
    --triggers \
    --no-tablespaces \
    -u "${DB_USER_NAME}" \
    "${DB_NAME}" \
  | gzip -9 > "${TMP_FILE}"

if [[ ! -s "${TMP_FILE}" ]]; then
  rm -f "${TMP_FILE}"
  echo "[ERRO] Arquivo de backup gerado está vazio." >&2
  exit 1
fi

mv "${TMP_FILE}" "${OUT_FILE}"
echo "[$(date '+%Y-%m-%d %H:%M:%S')] Backup salvo em: ${OUT_FILE} ($(du -h "${OUT_FILE}" | cut -f1))"

# Limpeza de backups antigos fora da janela de retenção
find "${BACKUP_DIR}" -type f -name "goldforge_${DB_NAME}_*.sql.gz" -mtime +"${RETENTION_DAYS}" -delete

# Cópia off-site opcional via rclone (ex.: Google Drive, Cloudflare R2, Backblaze B2)
if [[ -n "${RCLONE_REMOTE:-}" ]]; then
  if command -v rclone >/dev/null 2>&1; then
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] Enviando cópia off-site para '${RCLONE_REMOTE}'..."
    rclone copy "${OUT_FILE}" "${RCLONE_REMOTE}"
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] Cópia off-site concluída."
  else
    echo "[AVISO] RCLONE_REMOTE configurado, mas o binário 'rclone' não está instalado." >&2
  fi
fi
