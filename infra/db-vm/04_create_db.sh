#!/usr/bin/env bash
# 手順 4: パスワードを Secret Manager に用意し、DB とアプリ用ユーザーを作る
# 何度実行してもよい（パスワードは Secret Manager の最新版に合わせ直す）
set -euo pipefail
cd "$(dirname "$0")"
source ./config.sh
preflight

log "Secret Manager: $DB_SECRET"
if g secrets describe "$DB_SECRET" >/dev/null 2>&1; then
  echo "作成済み（最新版のパスワードを使う）"
else
  # 記号を含めない 32 文字（SQL や接続文字列でのエスケープを避ける）
  set +o pipefail
  tr -dc 'A-Za-z0-9' </dev/urandom | head -c 32 \
    | g secrets create "$DB_SECRET" --replication-policy=user-managed --locations="$REGION" --data-file=-
  set -o pipefail
fi
DB_PASSWORD=$(g secrets versions access latest --secret="$DB_SECRET")
[[ "$DB_PASSWORD" =~ ^[A-Za-z0-9]{16,}$ ]] || { echo "パスワードの形式が想定外です（英数字 16 文字以上）" >&2; exit 1; }

SUBNET_RANGE=$(g compute networks subnets describe "$SUBNET" --region="$REGION" --format='value(ipCidrRange)')

log "DB $DB_NAME とユーザーを作成"
echo "接続を許すホスト: $SUBNET_RANGE（VPC 内 / Cloud Run）, $IAP_RANGE（IAP 経由の管理作業）"
# SQL は標準入力で渡す（パスワードがコマンドライン引数やログに出ないように）
ssh_vm --command='sudo mysql --batch' <<SQL
CREATE DATABASE IF NOT EXISTS \`$DB_NAME\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

CREATE USER IF NOT EXISTS '$DB_USER'@'$SUBNET_RANGE' IDENTIFIED BY '$DB_PASSWORD';
CREATE USER IF NOT EXISTS '$DB_USER'@'$IAP_RANGE'    IDENTIFIED BY '$DB_PASSWORD';
ALTER USER '$DB_USER'@'$SUBNET_RANGE' IDENTIFIED BY '$DB_PASSWORD';
ALTER USER '$DB_USER'@'$IAP_RANGE'    IDENTIFIED BY '$DB_PASSWORD';

GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, DROP, INDEX, REFERENCES
  ON \`$DB_NAME\`.* TO '$DB_USER'@'$SUBNET_RANGE', '$DB_USER'@'$IAP_RANGE';

SELECT user, host FROM mysql.user WHERE user = '$DB_USER';
SHOW GRANTS FOR '$DB_USER'@'$SUBNET_RANGE';
SQL

log "完了"
cat <<EOF

次の手順（スキーマの適用）:
  # ターミナル 1
  gcloud --project=$PROJECT compute start-iap-tunnel $VM_NAME 3306 --local-host-port=localhost:13306 --zone=$ZONE
  # ターミナル 2
  mysql -h 127.0.0.1 -P 13306 -u $DB_USER -p $DB_NAME < ams-migrate/schema-mysql84.sql
  （パスワード: gcloud --project=$PROJECT secrets versions access latest --secret=$DB_SECRET）
EOF
