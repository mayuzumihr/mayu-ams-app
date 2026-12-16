# mayu-ams-app

出席管理システム（AMS）。教員が Web 画面で出席を登録し、別システムへデータを転送する。

> 注意: 同じ出席管理の別リポジトリ（neec-eiso-ams）が存在するが、公開相手・GCP プロジェクト・DB はすべて別。
> このリポジトリでは neec-eiso-ams のリソースや設定を参照・変更しないこと。
> 例外: DB スキーマは neec-eiso-ams のもの（旧 Cloud Shell プロジェクト）を土台として流用することにした（2026-12-14 決定）。
> 流用するのはスキーマ定義のコピーだけで、neec-eiso-ams の DB・GCP リソース・設定にはこれまでどおり触れない。

## 構成

- `ams-common/` : エンティティ、リポジトリ、共通処理
- `db/schema-mysql84.sql` : **スキーマの正本**（MySQL 8.4 用。旧 Cloud Shell プロジェクトの MariaDB 11.8 のスキーマを手直ししたもの）
- `db/demo-data.sql` : ポートフォリオ用のデモのテナント DEMO の架空データ（毎晩 DB の VM で流し直す。`infra/db-vm/06_demo_reset.sh`）
- `db/patches/` : 作成済みの DB にスキーマの変更を当てる SQL（何度流してもよいもの。`schema-mysql84.sql` の変更と同じ内容）
- `ams-db/`     : 将来の Flyway マイグレーション用（当面は使わない）
- `mayu-ams-web/`: 出席登録の Web アプリ（neec-eiso-ams の `app/` を移したもの。2026-12-15）→ Cloud Run サービス `mayu-ams-web`（詳細は `mayu-ams-web/CLAUDE.md`）
- `ams-web/`    : （予定。いまは `mayu-ams-web/` を使う）
- `ams-trans/`  : UI なしのデータ転送バッチ → Cloud Run Jobs `ams-trans`
- `infra/db-vm/`: 試作用 DB（GCE の VM 上の MySQL 8.4）の構築スクリプト。使い方は同じフォルダーの README.md
- `infra/cloud-run/`: Cloud Run と GitHub Actions からのデプロイの準備スクリプト。使い方は同じフォルダーの README.md

## 技術スタック

- Java 25 / Spring Boot（バージョンは親 pom.xml を参照）/ Maven（`./mvnw` を使う）
- DB: ローカルは Dev Container の MySQL 8.4（ホスト名 `db`、DB 名 `mayu_ams_app`）
- GCP プロジェクト: `mayu-ams-proto-stg`（region: asia-northeast1）

## よく使うコマンド

- ビルド: `./mvnw -q package`
- テスト: `./mvnw test`

## ルール

- 当面 Flyway は使わない。スキーマ変更は `db/schema-mysql84.sql` を直接編集する
  - テーブルは外部キーの依存順に並べる（参照先を先に書く）
  - MySQL 8.4 で警告が出ない書き方にする（整数型の表示幅は書かない、真偽値は `BOOLEAN`、JSON は `JSON` 型）
  - Flyway を導入するときは、その時点の `schema-mysql84.sql` を `V1__init.sql` にする
  - 変えたら `python3 db/tools/er_diagram.py` で README.md の ER 図を作り直す
- パスワード・鍵・接続情報をコードや設定ファイルに書かない。環境変数 / Secret Manager を使う
- 学生の実データ（氏名・学籍番号など）をテストデータやログに含めない
- `main` へ直接 push しない。ブランチを切って PR を作る
- デプロイは GitHub Actions 経由のみ。手元から `gcloud run deploy` しない
