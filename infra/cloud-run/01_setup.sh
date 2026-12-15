#!/usr/bin/env bash
# Cloud Run（mayu-ams-web）へ GitHub Actions からデプロイするための準備
#   API、Artifact Registry、サービスアカウント、シークレットの権限、Workload Identity 連携
# 何度実行してもよい（作成済みのものは飛ばす）。デプロイそのものはしない
set -euo pipefail
cd "$(dirname "$0")"
source ./config.sh
preflight

PROJECT_NUMBER=$(g projects describe "$PROJECT" --format='value(projectNumber)')

log "API を有効化"
g services enable run.googleapis.com artifactregistry.googleapis.com iamcredentials.googleapis.com \
  sts.googleapis.com secretmanager.googleapis.com compute.googleapis.com

log "Artifact Registry: $AR_REPO"
if g artifacts repositories describe "$AR_REPO" --location="$REGION" >/dev/null 2>&1; then
  echo "作成済み"
else
  g artifacts repositories create "$AR_REPO" --location="$REGION" --repository-format=docker \
    --description="mayu-ams-app のコンテナーイメージ"
fi

log "サービスアカウント（実行用）: $RUNTIME_SA"
g iam service-accounts describe "$RUNTIME_SA" >/dev/null 2>&1 \
  || g iam service-accounts create "$RUNTIME_SA_NAME" --display-name="mayu-ams-web (Cloud Run runtime)"

log "実行用のサービスアカウントに、シークレットを読む権限"
# ないシークレットがあっても残りの準備は続け、最後にエラーで終わる（ないままデプロイすると Cloud Run の起動で失敗するため）
MISSING_SECRETS=()
for secret in "$DB_SECRET" "${IDP_SECRETS[@]}"; do
  if g secrets describe "$secret" >/dev/null 2>&1; then
    g secrets add-iam-policy-binding "$secret" --member="serviceAccount:$RUNTIME_SA" \
      --role=roles/secretmanager.secretAccessor --format=none
    echo "$secret: OK"
  else
    echo "$secret: まだありません（README の「ID サービスのシークレット」を見て作り、もう一度実行してください）" >&2
    MISSING_SECRETS+=("$secret")
  fi
done

log "サービスアカウント（デプロイ用）: $DEPLOY_SA"
g iam service-accounts describe "$DEPLOY_SA" >/dev/null 2>&1 \
  || g iam service-accounts create "$DEPLOY_SA_NAME" --display-name="GitHub Actions deployer"

log "デプロイ用のサービスアカウントの権限"
# Cloud Run のデプロイと、未認証のアクセスを許す設定（ログインはアプリが行う）
g projects add-iam-policy-binding "$PROJECT" --member="serviceAccount:$DEPLOY_SA" \
  --role=roles/run.admin --condition=None --format=none
# DB の VM の内部 IP を調べる（ワークフローが DB_HOST に使う）
g projects add-iam-policy-binding "$PROJECT" --member="serviceAccount:$DEPLOY_SA" \
  --role=roles/compute.networkViewer --condition=None --format=none
# イメージの push（このリポジトリだけ）
g artifacts repositories add-iam-policy-binding "$AR_REPO" --location="$REGION" \
  --member="serviceAccount:$DEPLOY_SA" --role=roles/artifactregistry.writer --format=none
# 実行用のサービスアカウントをサービスに付ける（このアカウントだけ）
g iam service-accounts add-iam-policy-binding "$RUNTIME_SA" \
  --member="serviceAccount:$DEPLOY_SA" --role=roles/iam.serviceAccountUser --format=none

log "Workload Identity 連携: プール $WIF_POOL / プロバイダー $WIF_PROVIDER"
if g iam workload-identity-pools describe "$WIF_POOL" --location=global >/dev/null 2>&1; then
  echo "プールは作成済み"
else
  g iam workload-identity-pools create "$WIF_POOL" --location=global --display-name="GitHub Actions"
fi
# このリポジトリの $DEPLOY_BRANCH ブランチで動いた workflow のトークンだけを受け付ける
CONDITION="assertion.repository == '$GITHUB_REPO' && assertion.ref == 'refs/heads/$DEPLOY_BRANCH'"
if g iam workload-identity-pools providers describe "$WIF_PROVIDER" --location=global \
    --workload-identity-pool="$WIF_POOL" >/dev/null 2>&1; then
  g iam workload-identity-pools providers update-oidc "$WIF_PROVIDER" --location=global \
    --workload-identity-pool="$WIF_POOL" --attribute-condition="$CONDITION" --format=none
  echo "プロバイダーは作成済み（条件を合わせ直した）"
else
  g iam workload-identity-pools providers create-oidc "$WIF_PROVIDER" --location=global \
    --workload-identity-pool="$WIF_POOL" --display-name="GitHub Actions" \
    --issuer-uri="https://token.actions.githubusercontent.com" \
    --attribute-mapping="google.subject=assertion.sub,attribute.repository=assertion.repository,attribute.ref=assertion.ref" \
    --attribute-condition="$CONDITION"
fi
g iam service-accounts add-iam-policy-binding "$DEPLOY_SA" --role=roles/iam.workloadIdentityUser \
  --member="principalSet://iam.googleapis.com/projects/$PROJECT_NUMBER/locations/global/workloadIdentityPools/$WIF_POOL/attribute.repository/$GITHUB_REPO" \
  --format=none

if [ ${#MISSING_SECRETS[@]} -gt 0 ]; then
  echo >&2
  echo "エラー: Secret Manager に次のシークレットがありません: ${MISSING_SECRETS[*]}" >&2
  echo "README の「ID サービスのシークレット」の手順で、この名前のとおりに作ってから、もう一度実行してください" >&2
  echo "（今あるシークレット: $(g secrets list --format='value(name)' | tr '\n' ' ')）" >&2
  exit 1
fi

log "完了"
cat <<EOF

GitHub のリポジトリ $GITHUB_REPO の Settings → Secrets and variables → Actions → Variables に、次の 2 つを登録してください
（秘密の値ではないので Variables でよい）:
  GCP_WIF_PROVIDER = projects/$PROJECT_NUMBER/locations/global/workloadIdentityPools/$WIF_POOL/providers/$WIF_PROVIDER
  GCP_DEPLOY_SA    = $DEPLOY_SA
EOF
