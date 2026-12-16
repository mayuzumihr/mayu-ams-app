# mayu-ams-web

出席登録の Web アプリ（neec-eiso-ams の `app/` を移したもの。2026-12-15）→ Cloud Run サービス `mayu-ams-web`

- 単独の Maven プロジェクト（親 pom はまだない）。Java のパッケージ名は `net.mayuzumi.ams`（ドメイン mayuzumi.net。元は `jp.ac.neec.eiso.ams`）
- テストは `../db/schema-mysql84.sql` を読む。デプロイの設定は `.github/workflows/mayu-ams-web-deploy.yml`

## よく使うコマンド

- ビルド・テスト: `cd mayu-ams-web && ./mvnw test`（結合テストは Testcontainers で Docker を使う。Dev Container では docker-in-docker で動く。CI でも動く）
- ローカル起動: `mayu-ams-web/run-local.sh`（http://localhost:8080/。開発用のログインで `user00409` として入る）

## デモ用のログイン（ポートフォリオ用。2026-12-16）

- 方式が `DEMO` の ID サービス（`t_tenant_idp_types`）を `t_tenant_idps` に入れたテナントだけ、ログイン画面に「〜として試す」ボタンが出る（`DemoLoginController`）
- ボタン 1 つ = `t_tenant_idps` の 1 行。ログインするユーザーは `t_user_identities` の `idp_subject = 'demo'` で結び付ける
- **本物のユーザーがいるテナントには DEMO の行を入れない**（だれでもそのユーザーとしてログインできる）
- デモ用のユーザーは、ユーザー管理の画面から役割の変更・削除・結び付きの削除ができない。DEMO はアカウント登録の欄と CSV ファイルの欄に出ない
- デモのテナント `DEMO` のデータは `../db/demo-data.sql`（架空。権限レベル 1〜6 のボタン）。毎晩 DB の VM で流し直す。テストは `DemoDataIntegrationTest`
