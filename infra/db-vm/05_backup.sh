#!/usr/bin/env bash
# 手順 5: DB のバックアップ
#   1. データ用ディスクのスナップショットを毎日取る（ディスクごと戻す用）
#   2. mysqldump のダンプを毎日 Cloud Storage に送る（表・行の単位で戻す用。VM の外に置く）
# 何度実行してもよい。最後に、ダンプを 1 回実行して Cloud Storage に届くことを確かめる
set -euo pipefail
cd "$(dirname "$0")"
source ./config.sh
preflight

SA_EMAIL="$VM_SA_NAME@$PROJECT.iam.gserviceaccount.com"
BACKUP_URI="gs://$BACKUP_BUCKET/$BACKUP_PREFIX"

# ---------------------------------------------------------------------
log "スナップショットのスケジュール $SNAPSHOT_POLICY（毎日 $SNAPSHOT_START_UTC UTC、$SNAPSHOT_RETENTION_DAYS 日保存）"
if g compute resource-policies describe "$SNAPSHOT_POLICY" --region="$REGION" >/dev/null 2>&1; then
  echo "作成済み（時刻や保存日数を変えるときは、ディスクから外して消し、作り直す）"
else
  g compute resource-policies create snapshot-schedule "$SNAPSHOT_POLICY" \
    --region="$REGION" \
    --daily-schedule --start-time="$SNAPSHOT_START_UTC" \
    --max-retention-days="$SNAPSHOT_RETENTION_DAYS" \
    --on-source-disk-delete=keep-auto-snapshots \
    --storage-location="$REGION" \
    --description="ams-db のデータ用ディスクの毎日のスナップショット"
fi

log "データ用ディスク $DATA_DISK_NAME にスケジュールを付ける"
if g compute disks describe "$DATA_DISK_NAME" --zone="$ZONE" --format='value(resourcePolicies)' | grep -q "/$SNAPSHOT_POLICY\b"; then
  echo "付け済み"
else
  g compute disks add-resource-policies "$DATA_DISK_NAME" --zone="$ZONE" --resource-policies="$SNAPSHOT_POLICY"
fi

# ---------------------------------------------------------------------
log "Cloud Storage のバケット gs://$BACKUP_BUCKET"
if g storage buckets describe "gs://$BACKUP_BUCKET" >/dev/null 2>&1; then
  echo "作成済み"
else
  g storage buckets create "gs://$BACKUP_BUCKET" --location="$REGION" \
    --uniform-bucket-level-access --public-access-prevention
fi

log "古いダンプを消すルール（$BACKUP_RETENTION_DAYS 日）"
LIFECYCLE=$(mktemp)
trap 'rm -f "$LIFECYCLE"' EXIT
cat > "$LIFECYCLE" <<EOF
{"rule": [{"action": {"type": "Delete"},
           "condition": {"age": $BACKUP_RETENTION_DAYS, "matchesPrefix": ["$BACKUP_PREFIX/"]}}]}
EOF
g storage buckets update "gs://$BACKUP_BUCKET" --lifecycle-file="$LIFECYCLE"

log "VM のサービスアカウントに、バケットへ書く権限（作るだけ。読む・消すはできない）"
g storage buckets add-iam-policy-binding "gs://$BACKUP_BUCKET" \
  --member="serviceAccount:$SA_EMAIL" --role=roles/storage.objectCreator --format=none
echo "OK"

# ---------------------------------------------------------------------
log "VM にダンプのスクリプトと毎日のタイマーを置く"
g compute scp remote/ams-db-backup.sh remote/install_backup.sh "$VM_NAME:/tmp/" --zone="$ZONE" --tunnel-through-iap
ssh_vm --command="sudo \
  AMS_DB_NAME='$DB_NAME' \
  AMS_BACKUP_URI='$BACKUP_URI' \
  BACKUP_TIME_JST='$BACKUP_TIME_JST' \
  bash /tmp/install_backup.sh && rm -f /tmp/install_backup.sh /tmp/ams-db-backup.sh"

# ---------------------------------------------------------------------
log "ダンプを 1 回実行して確かめる（数分かかる）"
# 失敗したら、ログを表示してからエラーで終わる
ssh_vm --command="rc=0; sudo systemctl start ams-db-backup.service || rc=\$?; \
  sudo journalctl -u ams-db-backup.service --since=-15min --no-pager -o cat | tail -n 5; exit \$rc"
echo
g storage ls -l "$BACKUP_URI/" | tail -n 3

log "完了"
cat <<EOF

- スナップショット：毎日 $SNAPSHOT_START_UTC UTC（日本時間 +9 時間）、$SNAPSHOT_RETENTION_DAYS 日保存
    gcloud --project=$PROJECT compute snapshots list --filter="sourceDisk~$DATA_DISK_NAME"
- ダンプ：毎日 $BACKUP_TIME_JST（日本時間）、$BACKUP_URI/ に $BACKUP_RETENTION_DAYS 日保存
    gcloud --project=$PROJECT storage ls -l $BACKUP_URI/
  失敗していないかは VM で: systemctl status ams-db-backup.service
EOF
