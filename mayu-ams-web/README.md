# mayu-ams-web

出席管理の Web アプリ。neec-eiso-ams の `app/`（2026-12-14 の版）を移し、DB を MariaDB 11.8 から MySQL 8.4 に変えた。
Spring Boot 4.1 / Java 25 / Thymeleaf / Spring JDBC（JdbcClient）/ Spring Session JDBC。

## 移したときに変えたこと

- JDBC ドライバー：MariaDB Connector/J → MySQL Connector/J。接続先の既定は `mayu_ams_app`
- テスト：Testcontainers の DB を `mysql:8.4` にし、表は `../ams-migrate/schema-mysql84.sql` から作る
  （負荷の試験 `RateCsvLoadTest` は、MariaDB の連番の表 `seq_1_to_N` の代わりにビューを作る）
- デプロイ：`deploy.sh`（`gcloud run deploy --source`）をやめ、GitHub Actions（`.github/workflows/mayu-ams-web-deploy.yml`）でイメージを作ってデプロイする
- 開発用のログインのユーザー：匿名化したデータに合わせて `user00409`（システム管理者）
- Java のパッケージ名：`jp.ac.neec.eiso.ams` → `net.mayuzumi.ams`（groupId は `net.mayuzumi`。ドメイン mayuzumi.net から）。コードのコメントは元のまま

## ローカルで動かす（Dev Container）

```bash
mayu-ams-web/run-local.sh
```

Dev Container の MySQL（`db`）につなぎ、開発用のログイン（`application-local.yaml` の `ams.local`）で入る。
ブラウザーで http://localhost:8080/ を開く。別のユーザーで試すときは `AMS_LOCAL_USERID=user00001 mayu-ams-web/run-local.sh`。

## テスト

```bash
cd mayu-ams-web && ./mvnw test
```

結合テスト（`IntegrationTestBase` を継ぐもの）は Testcontainers で MySQL 8.4 を動かすので Docker が要る。
Dev Container では docker-in-docker の feature で Docker を動かしているので、手元でも `./mvnw test` で結合テストまで動く
（feature を足す前に作ったコンテナーは、リビルドが要る）。GitHub Actions でも PR ごとに動く。

## デプロイ

`main` にマージすると GitHub Actions がデプロイする。GCP 側の準備は `infra/cloud-run/README.md`。
