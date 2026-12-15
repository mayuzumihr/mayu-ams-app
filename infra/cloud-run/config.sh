# Cloud Run（mayu-ams-web）の準備スクリプトが使う設定。各スクリプトから source される。
# プロジェクト・ネットワーク・DB の値は infra/db-vm/config.sh と共通にする。
# ここの値を変えたら、.github/workflows/mayu-ams-web-deploy.yml の env も同じ値にする。

# shellcheck source=../db-vm/config.sh
source "$(dirname "${BASH_SOURCE[0]}")/../db-vm/config.sh"

# --- Cloud Run ---
SERVICE=mayu-ams-web
RUNTIME_SA_NAME=mayu-ams-web             # サービスが動くときのサービスアカウント
AR_REPO=ams                              # Artifact Registry（Docker）のリポジトリ

# ID サービスのクライアントシークレット（t_tenant_idps.client_secret_name）。
# Secret Manager に置き、Cloud Run には環境変数で渡す（ams-google-client-secret → AMS_GOOGLE_CLIENT_SECRET）
IDP_SECRETS=(ams-google-client-secret)

# --- GitHub Actions からのデプロイ（Workload Identity 連携。鍵ファイルは作らない） ---
GITHUB_REPO=mayuzumihr/mayu-ams-app
DEPLOY_BRANCH=main                       # このブランチの workflow だけがデプロイできる
DEPLOY_SA_NAME=github-deployer
WIF_POOL=github
WIF_PROVIDER=github-actions

RUNTIME_SA="$RUNTIME_SA_NAME@$PROJECT.iam.gserviceaccount.com"
DEPLOY_SA="$DEPLOY_SA_NAME@$PROJECT.iam.gserviceaccount.com"
