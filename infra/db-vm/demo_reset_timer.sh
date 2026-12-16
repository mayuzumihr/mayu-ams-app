#!/usr/bin/env bash
# デモ用のテナント（DEMO）の毎日のリセット（06_demo_reset.sh で作った VM の systemd タイマー）を、有効・無効に切り替える
#   使い方（リポジトリのルートで）：
#     infra/db-vm/demo_reset_timer.sh status    # いまの状態と、前回・次回の実行と、最近の結果
#     infra/db-vm/demo_reset_timer.sh disable   # 自動実行を止める（訪問者の変更が元に戻らなくなる）
#     infra/db-vm/demo_reset_timer.sh enable    # 自動実行を再開する（止めているあいだに時刻を過ぎていれば、すぐに 1 回流れる）
#     infra/db-vm/demo_reset_timer.sh run-now   # 自動実行の有効・無効に関係なく、今すぐ 1 回流す
# 時刻は変えない（変えるときは config.sh の DEMO_RESET_TIME_JST を直して 06_demo_reset.sh を実行する）。
# 06_demo_reset.sh を実行し直すと、タイマーは有効に戻る
set -euo pipefail
ACTION=${1:-}
case "$ACTION" in
  status|enable|disable|run-now) ;;
  *) echo "使い方: $0 status | enable | disable | run-now" >&2; exit 1 ;;
esac
cd "$(dirname "$0")"
source ./config.sh
preflight

TIMER=ams-demo-reset.timer
SERVICE=ams-demo-reset.service
# VM で実行するコマンド（タイマーがなければ 06_demo_reset.sh を案内する）
check="systemctl cat $TIMER >/dev/null 2>&1 || { echo 'タイマーがありません。先に infra/db-vm/06_demo_reset.sh を実行してください' >&2; exit 1; }"
show="echo; echo \"自動実行: \$(systemctl is-enabled $TIMER 2>/dev/null || true)（\$(systemctl is-active $TIMER 2>/dev/null || true)）\"; \
  systemctl list-timers $TIMER --all --no-pager; \
  echo; echo '最近の結果:'; sudo journalctl -u $SERVICE --since=-3days --no-pager -o short-iso | tail -n 6"

case "$ACTION" in
  status)  log "デモのリセットの状態"; cmd="$check; $show" ;;
  enable)  log "デモのリセットの自動実行を有効にする"; cmd="$check; sudo systemctl enable --now $TIMER; $show" ;;
  disable) log "デモのリセットの自動実行を無効にする"; cmd="$check; sudo systemctl disable --now $TIMER; $show" ;;
  run-now)
    log "デモのリセットを今すぐ 1 回流す"
    # 失敗しても、ログを表示してからエラーで終わる
    cmd="$check; rc=0; sudo systemctl start $SERVICE || rc=\$?; $show; exit \$rc" ;;
esac
ssh_vm --command="$cmd"
