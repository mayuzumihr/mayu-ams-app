#!/usr/bin/env bash
# 手順 6: デモ用のテナント（DEMO）の初期データを入れ、毎日元に戻す
#   db/demo-data.sql を VM に置き、毎日 $DEMO_RESET_TIME_JST（日本時間）に流す systemd のタイマーを作る。
#   最後に 1 回流して、データを入れる（初回の投入を兼ねる）
# 何度実行してもよい。db/demo-data.sql を直したときも、これを実行すると VM の SQL が新しくなる
# スキーマに方式 DEMO（t_tenant_idp_types。2026-12-16 に追加）がなければ入れる（db/patches/2026-12-16-demo-idp-type.sql）
set -euo pipefail
cd "$(dirname "$0")"
source ./config.sh
preflight

log "VM にデモのデータの SQL と、毎日のタイマーを置く"
g compute scp ../../db/demo-data.sql ../../db/patches/2026-12-16-demo-idp-type.sql remote/install_demo_reset.sh "$VM_NAME:/tmp/" --zone="$ZONE" --tunnel-through-iap
ssh_vm --command="sudo \
  AMS_DB_NAME='$DB_NAME' \
  DEMO_RESET_TIME_JST='$DEMO_RESET_TIME_JST' \
  bash /tmp/install_demo_reset.sh && rm -f /tmp/install_demo_reset.sh /tmp/demo-data.sql"

log "1 回流して確かめる"
# 失敗したら、ログを表示してからエラーで終わる
ssh_vm --command="rc=0; sudo systemctl start ams-demo-reset.service || rc=\$?; \
  sudo journalctl -u ams-demo-reset.service --since=-15min --no-pager -o cat | tail -n 5; exit \$rc"

log "完了"
cat <<EOM

- デモのログイン画面：<Cloud Run の URL>/login/DEMO
- リセット：毎日 $DEMO_RESET_TIME_JST（日本時間）。失敗していないかは VM で:
    systemctl status ams-demo-reset.service; systemctl list-timers ams-demo-reset.timer
EOM
