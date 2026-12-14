#!/usr/bin/env bash
# 手順 3: VM にデータ用ディスクをマウントし、MySQL 8.4 を入れて設定する
# 実際の処理は remote/install_mysql.sh（VM 上で root として実行）
# 何度実行してもよい
set -euo pipefail
cd "$(dirname "$0")"
source ./config.sh
preflight

log "インストールスクリプトを VM に転送"
g compute scp remote/install_mysql.sh "$VM_NAME:/tmp/install_mysql.sh" --zone="$ZONE" --tunnel-through-iap

log "VM 上で実行"
ssh_vm --command="sudo \
  MYSQL_APT_CONFIG_VERSION='$MYSQL_APT_CONFIG_VERSION' \
  MYSQL_APT_CONFIG_SHA256='$MYSQL_APT_CONFIG_SHA256' \
  MYSQL_SERIES='$MYSQL_SERIES' \
  DB_TIME_ZONE='$DB_TIME_ZONE' \
  DATA_DISK_DEVICE='$DATA_DISK_DEVICE' \
  bash /tmp/install_mysql.sh && rm -f /tmp/install_mysql.sh"

log "完了"
