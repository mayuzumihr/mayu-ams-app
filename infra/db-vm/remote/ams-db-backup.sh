#!/usr/bin/env bash
# DB のダンプを Cloud Storage に送る（VM 上で root として、systemd の ams-db-backup.service から実行される）
# 設定は /etc/default/ams-db-backup（AMS_DB_NAME, AMS_BACKUP_URI）。05_backup.sh が置く
# いったん VM の一時ファイルに書き、ダンプが最後まで成功したときだけ送る（途中で失敗した不完全なダンプを残さないため）
set -euo pipefail
: "${AMS_DB_NAME:?}" "${AMS_BACKUP_URI:?}"

NAME="${AMS_DB_NAME}_$(TZ=Asia/Tokyo date +%Y%m%d-%H%M%S).sql.gz"
TMP=$(mktemp -d /var/tmp/ams-db-backup.XXXXXX)
trap 'rm -rf "$TMP"' EXIT
chmod 700 "$TMP"

echo "ダンプ開始: $NAME"
# --single-transaction：InnoDB の表を、ロックせずに 1 時点の内容で取る（アプリを止めなくてよい）
# --quick：1 行ずつ読む（メモリの少ない e2-micro でも大きな表を扱える）
# root は auth_socket 認証なので、パスワードは要らない
nice -n 10 ionice -c 3 \
  mysqldump --single-transaction --quick --routines --events --triggers \
    --no-tablespaces --set-gtid-purged=OFF --default-character-set=utf8mb4 \
    "$AMS_DB_NAME" \
  | gzip -6 > "$TMP/$NAME"

# 最後の行（-- Dump completed）まであるか確かめる
zcat "$TMP/$NAME" | tail -n 1 | grep -q '^-- Dump completed' \
  || { echo "ダンプが最後まで書かれていません" >&2; exit 1; }
echo "ダンプ完了: $(du -h "$TMP/$NAME" | cut -f1)"

gcloud storage cp "$TMP/$NAME" "$AMS_BACKUP_URI/$NAME" --quiet
echo "送信完了: $AMS_BACKUP_URI/$NAME"
