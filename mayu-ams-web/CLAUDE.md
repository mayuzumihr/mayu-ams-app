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
- デモ用のユーザーは、ユーザー管理の画面から役割の変更・削除・ログインの登録（どの ID サービスでも）の削除ができない。DEMO はアカウント登録の欄と CSV ファイルの欄に出ない
- 実演用に、DEMO に Google のボタンを足し、持ち主の Google アカウントを `demo.admin` に結び付けられる（`../infra/db-vm/07_demo_google.sh`。設定は VM にだけ置き、リポジトリに書かない）
- デモのテナント `DEMO` のデータは `../db/demo-data.sql`（架空。権限レベル 1〜6 のボタン）。毎晩 DB の VM で流し直す。テストは `DemoDataIntegrationTest`

## アクセスログ（2026-12-16）

- `t_access_logs` に、ログイン（`InteractiveAuthenticationSuccessEvent`。デモのボタンも同じイベントを出す）と、ログインしている人の画面の閲覧（GET）・変更（POST など）を記録する（`accesslog` パッケージ）
- **IP アドレスと User-Agent は記録しない**。画面は URL の形（`/students/{studentCode}`）だけで、学籍番号などの値やクエリーは入れない。訪問はセッション ID のハッシュの先頭 16 文字で数える
- 見られるのはレベル 1（`Permission.ACCESS_LOGS_VIEW`）の `/access-logs`。古い記録は、そのテナントのログインのたびに `ams.access-log.retention-days`（180 日）を過ぎた分を消す
- デモのリセット（`db/demo-data.sql`）では消さない（デモの利用状況として残す）
- 裏で何度も呼ぶ URL（`/session`・`/csv/progress`・`/csv/busy`）と、先読み（ヘッダー `X-AMS-Prefetch`）は記録しない。新しくそういう URL を作ったら `AccessLogInterceptor.SKIPPED_PATTERNS` に足す
