#!/usr/bin/env bash
# 手順 1: API の有効化、Cloud NAT、ファイアウォール
# 何度実行してもよい（作成済みのものは飛ばす）
set -euo pipefail
cd "$(dirname "$0")"
source ./config.sh
preflight

log "API を有効化"
g services enable compute.googleapis.com iap.googleapis.com secretmanager.googleapis.com

log "ネットワーク $NETWORK / サブネット $SUBNET を確認"
g compute networks describe "$NETWORK" --format='value(name)' >/dev/null \
  || { echo "ネットワーク $NETWORK がありません" >&2; exit 1; }
SUBNET_RANGE=$(g compute networks subnets describe "$SUBNET" --region="$REGION" --format='value(ipCidrRange)')
echo "サブネットの範囲: $SUBNET_RANGE"

log "Cloud NAT（外部 IP なしの VM が apt でパッケージを取るため）"
if g compute routers describe "$NAT_ROUTER" --region="$REGION" >/dev/null 2>&1; then
  echo "ルーター $NAT_ROUTER は作成済み"
else
  g compute routers create "$NAT_ROUTER" --network="$NETWORK" --region="$REGION"
fi
if g compute routers nats describe "$NAT_NAME" --router="$NAT_ROUTER" --region="$REGION" >/dev/null 2>&1; then
  echo "NAT $NAT_NAME は作成済み"
else
  g compute routers nats create "$NAT_NAME" --router="$NAT_ROUTER" --region="$REGION" \
    --auto-allocate-nat-external-ips --nat-all-subnet-ip-ranges
fi

log "ファイアウォール: IAP から SSH と 3306"
if g compute firewall-rules describe "$FW_IAP" >/dev/null 2>&1; then
  echo "$FW_IAP は作成済み"
else
  g compute firewall-rules create "$FW_IAP" --network="$NETWORK" --direction=INGRESS \
    --source-ranges="$IAP_RANGE" --allow=tcp:22,tcp:3306 --target-tags="$NETWORK_TAG" \
    --description="IAP TCP forwarding to the AMS DB VM"
fi

log "ファイアウォール: VPC 内（$SUBNET_RANGE）から 3306"
if g compute firewall-rules describe "$FW_INTERNAL" >/dev/null 2>&1; then
  echo "$FW_INTERNAL は作成済み"
else
  g compute firewall-rules create "$FW_INTERNAL" --network="$NETWORK" --direction=INGRESS \
    --source-ranges="$SUBNET_RANGE" --allow=tcp:3306 --target-tags="$NETWORK_TAG" \
    --description="MySQL from inside the VPC (Cloud Run Direct VPC egress)"
fi

log "完了"
