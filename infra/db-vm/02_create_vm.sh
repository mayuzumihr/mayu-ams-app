#!/usr/bin/env bash
# 手順 2: サービスアカウント、内部 IP、データ用ディスク、VM の作成
# 何度実行してもよい（作成済みのものは飛ばす）
set -euo pipefail
cd "$(dirname "$0")"
source ./config.sh
preflight

SA_EMAIL="$VM_SA_NAME@$PROJECT.iam.gserviceaccount.com"

log "VM 用サービスアカウント $SA_EMAIL"
if g iam service-accounts describe "$SA_EMAIL" >/dev/null 2>&1; then
  echo "作成済み"
else
  # 権限は付けない。バックアップを Cloud Storage に送るときなどに必要な分だけ後で付ける
  g iam service-accounts create "$VM_SA_NAME" --display-name="AMS DB VM"
fi

log "内部 IP の予約 $VM_IP_NAME"
if g compute addresses describe "$VM_IP_NAME" --region="$REGION" >/dev/null 2>&1; then
  echo "予約済み"
else
  g compute addresses create "$VM_IP_NAME" --region="$REGION" --subnet="$SUBNET"
fi
VM_IP=$(g compute addresses describe "$VM_IP_NAME" --region="$REGION" --format='value(address)')
echo "内部 IP: $VM_IP"

log "データ用ディスク $DATA_DISK_NAME"
if g compute disks describe "$DATA_DISK_NAME" --zone="$ZONE" >/dev/null 2>&1; then
  echo "作成済み"
else
  g compute disks create "$DATA_DISK_NAME" --zone="$ZONE" --size="$DATA_DISK_SIZE" --type=pd-balanced
fi

log "VM $VM_NAME"
if g compute instances describe "$VM_NAME" --zone="$ZONE" >/dev/null 2>&1; then
  echo "作成済み"
else
  g compute instances create "$VM_NAME" \
    --zone="$ZONE" \
    --machine-type="$VM_MACHINE_TYPE" \
    --image-family="$VM_IMAGE_FAMILY" --image-project="$VM_IMAGE_PROJECT" \
    --boot-disk-size="$VM_BOOT_DISK_SIZE" --boot-disk-type=pd-balanced \
    --disk="name=$DATA_DISK_NAME,device-name=$DATA_DISK_DEVICE,mode=rw,boot=no,auto-delete=no" \
    --network="$NETWORK" --subnet="$SUBNET" \
    --private-network-ip="$VM_IP" --no-address \
    --tags="$NETWORK_TAG" \
    --service-account="$SA_EMAIL" --scopes=cloud-platform \
    --metadata=enable-oslogin=TRUE \
    --shielded-secure-boot --shielded-vtpm --shielded-integrity-monitoring \
    --deletion-protection
fi

log "IAP 経由で SSH できるまで待機"
for i in $(seq 1 20); do
  if ssh_vm --command='true' >/dev/null 2>&1; then echo "SSH できました"; break; fi
  [ "$i" -eq 20 ] && { echo "SSH できませんでした。少し待ってから 03 に進んでください" >&2; exit 1; }
  sleep 10
done

log "完了（内部 IP: $VM_IP。Cloud Run の接続先に使う）"
