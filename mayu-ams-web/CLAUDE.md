# mayu-ams-web

出席登録の Web アプリ（neec-eiso-ams の `app/` を移したもの。2026-12-15）→ Cloud Run サービス `mayu-ams-web`

- 単独の Maven プロジェクト（親 pom はまだない）。Java のパッケージ名は `net.mayuzumi.ams`（ドメイン mayuzumi.net。元は `jp.ac.neec.eiso.ams`）
- テストは `../ams-migrate/schema-mysql84.sql` を読む。デプロイの設定は `.github/workflows/mayu-ams-web-deploy.yml`

## よく使うコマンド

- ビルド・テスト: `cd mayu-ams-web && ./mvnw test`（結合テストは Testcontainers で Docker を使う。Dev Container では docker-in-docker で動く。CI でも動く）
- ローカル起動: `mayu-ams-web/run-local.sh`（http://localhost:8080/。開発用のログインで `user00409` として入る）
