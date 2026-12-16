#!/usr/bin/env bash
# VM 上で root として実行する（06_demo_reset.sh から呼ばれる）
# デモのデータの SQL と、毎日流す systemd のタイマーを置く。何度実行してもよい
set -euo pipefail
: "${AMS_DB_NAME:?}" "${DEMO_RESET_TIME_JST:?}"
[ "$(id -u)" -eq 0 ] || { echo "root で実行してください" >&2; exit 1; }

log() { printf '\n--> %s\n' "$*"; }

command -v mysql >/dev/null || { echo "VM に mysql がありません" >&2; exit 1; }

log "スキーマに方式 DEMO を入れる（db/patches/2026-12-16-demo-idp-type.sql。入れ済みでも同じ結果になる）"
mysql --default-character-set=utf8mb4 "$AMS_DB_NAME" < /tmp/2026-12-16-demo-idp-type.sql
rm -f /tmp/2026-12-16-demo-idp-type.sql

log "デモのデータの SQL"
install -d -m 755 /usr/local/share/ams
install -m 644 /tmp/demo-data.sql /usr/local/share/ams/demo-data.sql
cat > /etc/default/ams-demo-reset <<EOF2
AMS_DB_NAME=$AMS_DB_NAME
EOF2

log "systemd のサービスとタイマー（毎日 $DEMO_RESET_TIME_JST 日本時間）"
# root は auth_socket 認証なので、パスワードは要らない。SQL は 1 つのトランザクションで、失敗すれば何も変わらない
cat > /etc/systemd/system/ams-demo-reset.service <<'EOF2'
[Unit]
Description=AMS: reset the DEMO tenant data
Requires=mysql.service
After=mysql.service

[Service]
Type=oneshot
EnvironmentFile=/etc/default/ams-demo-reset
ExecStart=/bin/sh -c 'mysql --default-character-set=utf8mb4 "$AMS_DB_NAME" < /usr/local/share/ams/demo-data.sql && echo "デモのデータを入れ直しました"'
EOF2
cat > /etc/systemd/system/ams-demo-reset.timer <<EOF2
[Unit]
Description=AMS: daily reset of the DEMO tenant data

[Timer]
OnCalendar=*-*-* $DEMO_RESET_TIME_JST:00 Asia/Tokyo
# VM が止まっていて実行できなかった分は、起動したあとに実行する
Persistent=true

[Install]
WantedBy=timers.target
EOF2
systemctl daemon-reload
systemctl enable --now ams-demo-reset.timer
systemctl list-timers ams-demo-reset.timer --no-pager
