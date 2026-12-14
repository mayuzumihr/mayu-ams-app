# mayu-ams-app

出席管理システム（AMS）。教員が Web 画面で出席を登録し、別システムへデータを転送する。

> 注意: 同じ出席管理の別リポジトリ（neec-eiso-ams）が存在するが、公開相手・GCP プロジェクト・DB はすべて別。
> このリポジトリでは neec-eiso-ams のリソースや設定を参照・変更しないこと。

## 構成

- `ams-common/` : エンティティ、リポジトリ、共通処理
- `ams-db/`     : Flyway マイグレーション（スキーマの正本は `ams-db/src/main/resources/db/migration`）
- `ams-web/`    : 出席登録の Web アプリ → Cloud Run サービス `ams-web`
- `ams-trans/`  : UI なしのデータ転送バッチ → Cloud Run Jobs `ams-trans`

## 技術スタック

- Java 21 / Spring Boot（バージョンは親 pom.xml を参照）/ Maven（`./mvnw` を使う）
- DB: ローカルは Dev Container の MySQL 8.4（ホスト名 `db`、DB 名 `mayu_ams_app`）
- GCP プロジェクト: `mayu-ams-proto-stg`（region: asia-northeast1）

## よく使うコマンド

- ビルド: `./mvnw -q package`
- テスト: `./mvnw test`
- Web をローカル起動: `./mvnw -pl ams-web spring-boot:run -Dspring-boot.run.profiles=local`

## ルール

- スキーマ変更は必ず Flyway の新しいマイグレーションファイル（`V{n}__説明.sql`）で行う。既存のマイグレーションは書き換えない
- パスワード・鍵・接続情報をコードや設定ファイルに書かない。環境変数 / Secret Manager を使う
- 学生の実データ（氏名・学籍番号など）をテストデータやログに含めない
- `main` へ直接 push しない。ブランチを切って PR を作る
- デプロイは GitHub Actions 経由のみ。手元から `gcloud run deploy` しない
