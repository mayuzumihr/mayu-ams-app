# DB 用 VM の構築スクリプトが共通で使う設定。各スクリプトから source される。
# 値を変えるときはここだけを直す。

# --- GCP ---
PROJECT=mayu-ams-proto-stg
REGION=asia-northeast1
ZONE=asia-northeast1-b
NETWORK=default
SUBNET=default

# --- ネットワーク ---
NAT_ROUTER=ams-nat-router
NAT_NAME=ams-nat
NETWORK_TAG=ams-mysql                    # ファイアウォールの対象を絞るタグ
FW_IAP=ams-allow-iap-to-db               # IAP → VM（SSH, 3306）
FW_INTERNAL=ams-allow-internal-mysql     # VPC 内（Cloud Run）→ VM（3306）
IAP_RANGE=35.235.240.0/20                # IAP TCP 転送の送信元（Google 固定）

# --- VM ---
VM_NAME=ams-db
VM_MACHINE_TYPE=e2-micro                 # 2 vCPU（共有）・メモリ 1GB
VM_IMAGE_FAMILY=debian-12
VM_IMAGE_PROJECT=debian-cloud
VM_BOOT_DISK_SIZE=10GB
VM_SA_NAME=ams-db-vm                     # VM 専用のサービスアカウント（初期状態では権限なし）
VM_IP_NAME=ams-db-internal-ip            # 予約する内部 IP の名前
DATA_DISK_NAME=ams-db-data               # MySQL のデータ用ディスク（VM を消しても残る）
DATA_DISK_SIZE=20GB
DATA_DISK_DEVICE=mysql-data              # VM 内では /dev/disk/by-id/google-mysql-data になる

# --- MySQL ---
# MySQL 公式 APT リポジトリの設定パッケージ。版を上げるときは SHA-256 も更新する
#   https://dev.mysql.com/downloads/repo/apt/
MYSQL_APT_CONFIG_VERSION=0.8.40-1
MYSQL_APT_CONFIG_SHA256=41a796dd6ea681aef4675d3b0b27924873d4f9777e524facf7693eabdf232e93
MYSQL_SERIES=mysql-8.4-lts
DB_TIME_ZONE=+09:00                      # ローカルの Dev Container（JST）と揃える

# --- DB ---
DB_NAME=mayu_ams_app
DB_USER=mayu_ams_app
DB_SECRET=ams-db-password                # パスワードを置く Secret Manager のシークレット名

# --- バックアップ（05_backup.sh） ---
# 1. データ用ディスクのスナップショット（ディスクごと戻す）
SNAPSHOT_POLICY=ams-db-data-daily        # スナップショットのスケジュール（リソース ポリシー）
SNAPSHOT_START_UTC=18:00                 # 開始時刻（UTC。18:00 = 日本時間 3:00）。毎日
SNAPSHOT_RETENTION_DAYS=7
# 2. mysqldump を Cloud Storage へ（表・行の単位で戻す。VM の外に置く）
BACKUP_BUCKET="$PROJECT-db-backup"       # バケット名は全世界で一意
BACKUP_PREFIX=mysqldump
BACKUP_RETENTION_DAYS=30                 # これより古いダンプはライフサイクルで消す
BACKUP_TIME_JST=02:00                    # 毎日この時刻（日本時間）に VM の systemd タイマーで実行

# --- デモ用のテナントのリセット（06_demo_reset.sh） ---
# db/demo-data.sql を毎日流し、デモを試した人の変更を元に戻す（DEMO テナントだけ。ほかのテナントには触れない）
DEMO_RESET_TIME_JST=04:00                # 毎日この時刻（日本時間）に VM の systemd タイマーで実行（バックアップのあと）

# --- デモ用のテナントの Google のログイン（07_demo_google.sh。実演用） ---
# OAuth クライアント（クライアント ID とシークレットの名前）は、このテナント・ID サービスの行のものを使い回す
# （組織のドメイン hd の制限は付けない。登録した Google アカウントだけがログインできる）
DEMO_GOOGLE_CLIENT_FROM="NEEC/GOOGLE"    # テナントコード/ID サービスコード
DEMO_GOOGLE_USER=demo.admin              # 結び付ける DEMO のユーザー（既定はシステム管理者。レベル 1）

# ---------------------------------------------------------------------

# 必ず対象プロジェクトを明示して gcloud を呼ぶ（gcloud の既定プロジェクトに依存しない）
g() { gcloud --project="$PROJECT" --quiet "$@"; }

log() { printf '\n\033[1m==> %s\033[0m\n' "$*"; }

preflight() {
  command -v gcloud >/dev/null || { echo "gcloud が見つかりません（Cloud Shell で実行するか、gcloud CLI を入れてください）" >&2; exit 1; }
  if [ "$PROJECT" != "mayu-ams-proto-stg" ]; then
    echo "PROJECT が想定外です: $PROJECT" >&2; exit 1
  fi
  local account
  account=$(gcloud auth list --filter=status:ACTIVE --format='value(account)' 2>/dev/null | head -n1)
  [ -n "$account" ] || { echo "gcloud にログインしていません（gcloud auth login）" >&2; exit 1; }
  echo "project=$PROJECT  account=$account"
}

ssh_vm() { g compute ssh "$VM_NAME" --zone="$ZONE" --tunnel-through-iap "$@"; }
