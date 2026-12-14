#!/usr/bin/env bash
# 作成済みの VM のマシンタイプを config.sh の VM_MACHINE_TYPE に合わせる
# VM を一度停止する（その間 DB は使えない）。ディスクと内部 IP はそのまま
set -euo pipefail
cd "$(dirname "$0")"
source ./config.sh
preflight

CURRENT=$(g compute instances describe "$VM_NAME" --zone="$ZONE" --format='value(machineType.basename())')
echo "現在: $CURRENT  →  変更後: $VM_MACHINE_TYPE"
if [ "$CURRENT" = "$VM_MACHINE_TYPE" ]; then
  echo "変更の必要はありません"; exit 0
fi

read -r -p "VM $VM_NAME を停止してマシンタイプを変更します。よろしいですか？ [y/N] " ans
[[ "$ans" =~ ^[Yy]$ ]] || { echo "中止しました"; exit 1; }

log "停止"
g compute instances stop "$VM_NAME" --zone="$ZONE"
log "マシンタイプを $VM_MACHINE_TYPE に変更"
g compute instances set-machine-type "$VM_NAME" --zone="$ZONE" --machine-type="$VM_MACHINE_TYPE"
log "起動"
g compute instances start "$VM_NAME" --zone="$ZONE"

log "IAP 経由で SSH できるまで待機"
for i in $(seq 1 20); do
  if ssh_vm --command='true' >/dev/null 2>&1; then echo "SSH できました"; break; fi
  [ "$i" -eq 20 ] && { echo "SSH できませんでした。少し待ってから確認してください" >&2; exit 1; }
  sleep 10
done

log "完了"
