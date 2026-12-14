# DB 用 VM（MySQL 8.4）の構築

試作段階の DB を GCE の VM 上の MySQL 8.4 で動かすためのスクリプト。
設定値は `config.sh` にまとめてある。

## 構成

- VM `ams-db`（e2-micro：メモリ 1GB / Debian 12、asia-northeast1-b）。外部 IP は持たない
  - メモリが 2GB 未満の場合、`03` がスワップ 1GB と MySQL の省メモリ設定（performance_schema オフなど）を入れる
  - 作成済みの VM のマシンタイプを変えるときは、`config.sh` を直してから `change_machine_type.sh` を実行する（VM が一度止まる）
- MySQL のデータは別ディスク `ams-db-data` に置く（VM を消してもディスクは残る）
- 3306 番ポートに接続できるのは次の 2 つだけ
  - VPC 内（Cloud Run の Direct VPC egress）
  - IAP（35.235.240.0/20）経由の管理作業
- パスワードは Secret Manager `ams-db-password` に置く
- 外部 IP がない VM でも apt が使えるよう Cloud NAT を置く

## 前提

- `gcloud` が使えること。この Dev Container には入っていないので、Cloud Shell でリポジトリを clone して実行するのが簡単
- 実行するアカウントに、プロジェクト `mayu-ams-proto-stg` で次の権限があること
  - Compute、IAM サービスアカウント、Secret Manager の作成・管理
  - IAP トンネル（`roles/iap.tunnelResourceAccessor`）
  - OS Login での sudo（`roles/compute.osAdminLogin`）

  プロジェクトのオーナーならすべて揃っている

## 手順

リポジトリのルートで、上から順に実行する。どれも何度実行してもよい（作成済みのものは飛ばす）。

```bash
infra/db-vm/01_network.sh       # API の有効化、Cloud NAT、ファイアウォール
infra/db-vm/02_create_vm.sh     # サービスアカウント、内部 IP、データ用ディスク、VM
infra/db-vm/03_install_mysql.sh # ディスクのマウント、MySQL 8.4 のインストールと設定
infra/db-vm/04_create_db.sh     # パスワード（Secret Manager）、DB、アプリ用ユーザー
```

`04` の最後に、スキーマを適用する方法（IAP トンネル + `mysql`）が表示される。

## メモ

- VM には削除保護（`--deletion-protection`）を付けている。消すときは先に解除する
- root は `auth_socket` 認証。VM に SSH して `sudo mysql` で入る
  - SSH: `gcloud compute ssh ams-db --zone=asia-northeast1-b --tunnel-through-iap`
- タイムゾーンは `+09:00`（ローカルの Dev Container と同じ JST）
- アプリ用ユーザーには DDL の権限（CREATE / ALTER / DROP など）も付けている。スキーマを当てるため。本番では DDL 用とアプリ用に分けたい
- バックアップ（スナップショットのスケジュール、`mysqldump` から Cloud Storage へ）はまだ設定していない
- MySQL の APT 設定パッケージ（`mysql-apt-config`）に入っている署名鍵の期限は 2027-10-23。それまでに `config.sh` の版と SHA-256 を更新すること
