# 出席管理システム（mayu-ams-app）

学校の教員が Web 画面で授業の出席を登録し、出席率のリストを作るためのシステムです。
1 つのアプリと DB で複数の学校（テナント）を扱うマルチテナントの構成で、Google Cloud の Cloud Run で動いています。

## デモ

**https://mayu-ams-web-59690793203.asia-northeast1.run.app/login/DEMO**

架空の学校「デモ情報専門学校（架空）」のデータで、アカウントの登録なしで試せます。

- 役割（権限レベル 1〜6）ごとのボタンから、その役割のユーザーとしてログインします。レベルによって、メニューとできる操作が変わります
- 出席の入力、講義・学生の登録などもそのまま試せます。データは毎日 4:00（日本時間）に元に戻ります
- 「システム管理者」では、ユーザー・役割の管理や、アクセスログ（だれがどの画面を使ったか）も見られます

| ボタン | 権限レベル | できること |
|---|---|---|
| システム管理者 | 1 | すべての操作（設定、ユーザー、アクセスログ） |
| 教務課職員 | 2 | 講義・学生の登録 |
| 学科長 | 3 | すべての講義の出席を入力 |
| 担任教員 | 4 | 担当以外の講義も参照 |
| 一般教員 | 5 | 担当の講義だけ |
| 非常勤講師 | 6 | 担当の講義を参照のみ |

## 主な機能

- **出席の登録**：講義・日付ごとの一覧で入力（一括の設定、前回からの写し）。学生ごとの月の一覧
- **講義・学生の管理**：画面と CSV ファイルでの登録・変更、学科・学年などの属性での絞り込み
- **出席率のリスト**：学生別・講義別の時限出席率。大きなリストは裏で作って CSV でダウンロード
- **ファイル操作**：出席の一括アップロード・ダウンロード
- **設定**：出席区分、属性（学科・学年などの木構造）、役割と権限レベル
- **ユーザーとログイン**：Google などの ID サービスでのシングルサインオン（OIDC）。ユーザーごとに使える ID サービスを登録
- **アクセスログ**：ログイン・画面の閲覧・変更を記録し、管理者が画面で集計と一覧を見られる

## 設計で気を付けたこと

- **テナントの分離**：DB へのアクセスはテナントの部品（`TenantJdbc`）だけが行い、SQL にテナントの条件を必ず入れる。
  テストでは、すべての SQL にテナントの条件があるかを検査する（`TenantSqlChecker`）。パッケージの依存の決まりは ArchUnit で守る
- **権限**：画面に出さない操作も、サーバー側で権限レベルを確かめる。画面を迂回した送信を試すテストがある（`ScreenBypassIntegrationTest`）
- **ログイン**：テナントの DB に登録した ID サービスでの OIDC ログイン。登録したアカウントだけが入れる。
  セッションの固定化対策、CSRF、ログインの有効期限、同じブラウザーでの複数の画面からの同時ログインに対応
- **個人の情報**：アクセスログには IP アドレスと User-Agent を残さず、画面は URL の形（`/students/{studentCode}`）だけを記録する。
  デモの Google ログイン用のメールアドレスなどはリポジトリに置かない
- **秘密の情報**：パスワードや OAuth のクライアントシークレットは Secret Manager に置き、コードと設定ファイルに書かない
- **デモ**：デモ用のログインはテナントの設定（ID サービスの方式 `DEMO`）で、本物のユーザーのいるテナントには付けない。
  デモ用のユーザーは画面から削除や役割の変更ができない

## 構成

```mermaid
flowchart LR
  user[ブラウザー] -->|HTTPS| run[Cloud Run<br>mayu-ams-web]
  user -->|OIDC| google[Google アカウント]
  run -->|Direct VPC egress| vm[(GCE の VM<br>MySQL 8.4)]
  run --> sm[Secret Manager]
  vm -->|毎日のダンプ| gcs[Cloud Storage]
  gh[GitHub Actions] -->|テスト・ビルド・デプロイ| run
```

| 分類 | 使っているもの |
|---|---|
| 言語・フレームワーク | Java 25、Spring Boot 4.1（Spring MVC、Spring Security の OAuth2 / OIDC ログイン、Spring Session JDBC）、Thymeleaf、Pico CSS |
| DB | MySQL 8.4（GCE の VM。毎日のスナップショットと mysqldump の Cloud Storage へのバックアップ、デモのデータの毎日のリセットは systemd のタイマー） |
| 実行環境 | Cloud Run（Direct VPC egress で VM の DB へ）、Secret Manager、Artifact Registry |
| テスト | JUnit 5、MockMvc、Testcontainers（MySQL 8.4）、ArchUnit。結合テストを含めて約 440 件 |
| CI/CD | GitHub Actions：プル リクエストでテスト、`main` へのマージでテストのあと Cloud Run にデプロイ（Workload Identity 連携） |
| 開発環境 | Dev Container（Java と MySQL のコンテナ） |

## リポジトリの中身

| パス | 内容 |
|---|---|
| `mayu-ams-web/` | Web アプリ（Spring Boot）。使い方は `mayu-ams-web/CLAUDE.md` |
| `db/schema-mysql84.sql` | DB のスキーマの正本 |
| `db/demo-data.sql` | デモの学校の架空のデータ（毎日流し直す） |
| `db/patches/` | 作成済みの DB に当てるスキーマの変更 |
| `infra/db-vm/` | DB の VM の構築・バックアップ・デモのリセットのスクリプト（`README.md`） |
| `infra/cloud-run/` | Cloud Run と GitHub Actions からのデプロイの準備（`README.md`） |
| `.github/workflows/` | テストとデプロイ |

## 手元で動かす

Dev Container で開き、次を実行します（結合テストは Testcontainers で Docker を使います）。

```bash
cd mayu-ams-web
./mvnw test          # テスト
./run-local.sh       # http://localhost:8080/ で起動（開発用のログイン）
```
