#!/usr/bin/env bash
# VM 上で root として実行する（05_backup.sh から呼ばれる）
# ダンプのスクリプトと、毎日実行する systemd のタイマーを置く。何度実行してもよい
set -euo pipefail
: "${AMS_DB_NAME:?}" "${AMS_BACKUP_URI:?}" "${BACKUP_TIME_JST:?}"
[ "$(id -u)" -eq 0 ] || { echo "root で実行してください" >&2; exit 1; }

log() { printf '\n--> %s\n' "$*"; }

for cmd in curl python3 openssl mysqldump; do
  command -v "$cmd" >/dev/null || { echo "VM に $cmd がありません" >&2; exit 1; }
done

log "スクリプトと設定"
install -m 755 /tmp/ams-db-backup.sh /usr/local/sbin/ams-db-backup.sh
cat > /etc/default/ams-db-backup <<EOF
AMS_DB_NAME=$AMS_DB_NAME
AMS_BACKUP_URI=$AMS_BACKUP_URI
EOF

log "systemd のサービスとタイマー（毎日 $BACKUP_TIME_JST 日本時間）"
cat > /etc/systemd/system/ams-db-backup.service <<'EOF'
[Unit]
Description=AMS: mysqldump to Cloud Storage
Requires=mysql.service
After=mysql.service network-online.target
Wants=network-online.target

[Service]
Type=oneshot
EnvironmentFile=/etc/default/ams-db-backup
ExecStart=/usr/local/sbin/ams-db-backup.sh
EOF
cat > /etc/systemd/system/ams-db-backup.timer <<EOF
[Unit]
Description=AMS: daily mysqldump to Cloud Storage

[Timer]
OnCalendar=*-*-* $BACKUP_TIME_JST:00 Asia/Tokyo
# VM が止まっていて実行できなかった分は、起動したあとに実行する
Persistent=true
RandomizedDelaySec=5min

[Install]
WantedBy=timers.target
EOF
systemctl daemon-reload
systemctl enable --now ams-db-backup.timer
systemctl list-timers ams-db-backup.timer --no-pager
