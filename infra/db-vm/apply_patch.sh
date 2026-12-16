#!/usr/bin/env bash
# 作成済みの DB に、スキーマの変更（db/patches/ の SQL）を当てる
#   使い方（リポジトリのルートで）：infra/db-vm/apply_patch.sh db/patches/<ファイル名>.sql [...]
#   db/patches/ の SQL は何度流してもよいように書いてある。VM の root（auth_socket）で流す
set -euo pipefail
[ $# -ge 1 ] || { echo "使い方: $0 db/patches/<ファイル名>.sql [...]" >&2; exit 1; }
for f in "$@"; do
  [ -f "$f" ] || { echo "ファイルがありません: $f" >&2; exit 1; }
done
FILES=$(realpath "$@")
cd "$(dirname "$0")"
source ./config.sh
preflight

for f in $FILES; do
  name=$(basename "$f")
  log "$name を流す"
  g compute scp "$f" "$VM_NAME:/tmp/$name" --zone="$ZONE" --tunnel-through-iap
  ssh_vm --command="sudo mysql --default-character-set=utf8mb4 '$DB_NAME' < '/tmp/$name'; rc=\$?; rm -f '/tmp/$name'; exit \$rc"
done
log "完了"
