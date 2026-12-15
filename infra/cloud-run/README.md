# Cloud Run（mayu-ams-web）の準備

`mayu-ams-web` は GitHub Actions（`.github/workflows/mayu-ams-web-deploy.yml`）だけがデプロイする。
ここには、そのために GCP 側で一度だけ行う準備をまとめた。設定値は `config.sh`（プロジェクト・ネットワーク・DB は `infra/db-vm/config.sh`）。

## 構成

- サービス `mayu-ams-web`（asia-northeast1）。誰でも開ける（`--allow-unauthenticated`）。ログインはアプリが ID サービス（Google など）で行う
- DB の VM（`ams-db`）へは Direct VPC egress（`default` サブネット）でつなぐ。VM のファイアウォールと MySQL のユーザーは `infra/db-vm/` で作成済み
- 実行用のサービスアカウント `mayu-ams-web`：Secret Manager の `ams-db-password` と ID サービスのシークレットを読めるだけ
- デプロイ用のサービスアカウント `github-deployer`：GitHub Actions が Workload Identity 連携で使う（鍵ファイルは作らない）。
  `mayuzumihr/mayu-ams-app` の `main` ブランチで動いた workflow だけが使える
- イメージは Artifact Registry `ams` に置く

## 手順

Cloud Shell で、リポジトリのルートから実行する（先に `infra/db-vm/` の手順を終えておく）。

### 1. ID サービスのシークレット

DB の `t_tenant_idps` で、ID サービスごとにシークレットの名前（`client_secret_name`）を決めている。
いまのデータでは `NEEC` / `GOOGLE` が `ams-google-client-secret`。

1. Google Cloud コンソールの「API とサービス → 認証情報」で、プロジェクト `mayu-ams-proto-stg` に OAuth クライアント ID（ウェブ アプリケーション）を作る
2. 承認済みのリダイレクト URI は、サービスの URL が決まってから（手順 4 のあと）足す：
   `https://<サービスの URL>/login/oauth2/code/NEEC.GOOGLE`（最後は「テナントコード.ID サービスコード」）
3. クライアントシークレットを Secret Manager に入れる（画面やログに出さないよう、標準入力から渡す）

   ```bash
   gcloud --project=mayu-ams-proto-stg secrets create ams-google-client-secret \
     --replication-policy=user-managed --locations=asia-northeast1 --data-file=-
   # ここにシークレットを貼り付け、Enter のあと Ctrl+D
   ```

4. DB の `t_tenant_idps.client_id` を、新しいクライアント ID に変える（いまの値は移行元のもの）

### 2. GCP の準備

```bash
infra/cloud-run/01_setup.sh
```

シークレットの名前は `t_tenant_idps.client_secret_name`（と `config.sh` の `IDP_SECRETS`）のとおりにする。
Secret Manager にないシークレットがあると、`01_setup.sh` は残りの準備をしたうえで、最後にエラーで終わる（その名前で作り、もう一度実行する）。

最後に表示される 2 つの値を、GitHub の Settings → Secrets and variables → Actions → **Variables** に登録する
（`GCP_WIF_PROVIDER`、`GCP_DEPLOY_SA`）。

### 3. デプロイ

`mayu-ams-web/` などを変えた PR を `main` にマージすると、テストのあとにデプロイされる。
今すぐデプロイするときは、GitHub の Actions → mayu-ams-web → Run workflow（`main` を選ぶ）。

### 4. 確認

```bash
gcloud --project=mayu-ams-proto-stg run services describe mayu-ams-web --region=asia-northeast1 --format='value(status.url)'
```

URL を開き、`/login/NEEC` からログインできることを確かめる。URL が決まったら、手順 1 の 2 のリダイレクト URI を足す。

## メモ

- DB の接続の数：アプリは 1 インスタンスにつき 10、`--max-instances=3` で最大 30。VM（e2-micro）の `max_connections` は 50
- `--min-instances=0` なので、しばらく使わないと最初の画面が数秒遅い
- ID サービスを増やしたら、`config.sh` の `IDP_SECRETS` とワークフローの `SECRETS` の両方に足し、`01_setup.sh` をもう一度実行する
