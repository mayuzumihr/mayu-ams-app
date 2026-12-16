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

### DB（ER 図）

MySQL 8.4。テナントごとのデータの表はどれも `tenant_code` を持ち、アクセスログ以外は主キーの先頭に置いて分けている（ID サービスの種類 `t_tenant_idp_types` だけはテナントで共通）。
スキーマの正本は [`db/schema-mysql84.sql`](db/schema-mysql84.sql)。

<!-- er:start -->
<!-- db/tools/er_diagram.py が db/schema-mysql84.sql から作る。手で直さない -->

#### テナント・ログイン・ユーザー

```mermaid
erDiagram
  t_tenants ||--o{ t_tenant_idps : "tenant_code"
  t_tenant_idp_types ||--o{ t_tenant_idps : "idp_type"
  t_tenants ||--o{ t_user_roles : "tenant_code"
  t_user_roles ||--o{ t_users : "role_code"
  t_tenant_idps ||--o{ t_user_identities : "idp_code"
  t_users ||--o{ t_user_identities : "user_id"
  t_tenants ||--o{ t_access_logs : "tenant_code"
  t_tenants {
    varchar tenant_code PK "テナントコード"
    varchar tenant_name "テナント名"
    varchar student_code_lengths "学籍番号の使える文字数（例：8,9。ALL はすべて）"
    varchar lecture_code_lengths "講義コードの使える文字数（例：8,9,10,11。ALL はすべて）"
    tinyint lecture_period_max_value "講義の時限の最大番号"
    char unrecorded_status_code "未入力の出席区分コード"
    varchar logo_dir_name "ロゴのサブディレクトリー名"
    varchar logo_file_name "ロゴのファイル名"
  }
  t_tenant_idp_types {
    varchar idp_type PK "ID サービスの種類"
    varchar idp_type_name "種類の名前"
    varchar protocol "方式（OIDC / SAML / DEMO）"
    varchar icon_name "ボタンのアイコン"
  }
  t_tenant_idps {
    varchar tenant_code PK,FK "テナントコード"
    varchar idp_code PK "ID サービスコード"
    varchar idp_type FK "ID サービスの種類"
    varchar idp_name "ボタンの表示名"
    tinyint display_order "表示順"
    varchar issuer_uri "issuer の URI（SAML はメタデータの URI）"
    varchar client_id "クライアント ID"
    varchar client_secret_name "クライアントシークレットのシークレット名"
    varchar scopes "スコープ（空白区切り）"
    varchar subject_claim "アカウント ID の項目"
    varchar match_type "初回照合の方法（CLAIM / SUBJECT）"
    varchar match_claim "初回照合の項目"
    json settings "追加の設定"
  }
  t_user_roles {
    varchar tenant_code PK,FK "テナントコード"
    varchar role_code PK "立場コード"
    varchar role_name "立場の名前"
    tinyint permission_level "権限レベル（1〜6。小さいほど強い）"
    boolean manages_instructors "講義担当者を操作できる"
    boolean assignable_as_instructor "講義を担当することができる"
    tinyint required_attr_level_student_lists "学生別の出席率リスト（①②）で指定する属性（attr_no 1〜この値。0 は指定なし）"
    tinyint required_attr_level_lecture_lists "講義別の出席率リスト（③④）で指定する属性"
    tinyint required_attr_level_bulk_download "ファイル操作の出席の一括ダウンロード【講義ごと】で指定する属性（講義の attr_no）"
    tinyint required_attr_level_bulk_download_students "ファイル操作の出席の一括ダウンロード【学生ごと】で指定する属性（学生の attr_no）"
    tinyint display_order "表示順"
  }
  t_users {
    varchar tenant_code PK,FK "テナントコード"
    varchar user_id PK "ユーザーID"
    varchar role_code FK "立場コード"
    varchar family_name "氏名（姓）"
    varchar given_name "氏名（名）"
    varchar family_name_kana "氏名（姓のフリガナ）"
    varchar given_name_kana "氏名（名のフリガナ）"
    varchar short_name "略称"
    varchar email "メールアドレス（連絡用）"
    datetime last_accessed_at "最終アクセス日時"
  }
  t_user_identities {
    varchar tenant_code PK,FK "テナントコード"
    varchar user_id PK,FK "ユーザーID"
    varchar idp_code PK,FK "ID サービスコード"
    varchar match_value "初回照合の値"
    varchar idp_subject "ID サービスのアカウント ID"
    datetime linked_at "結び付けた日時"
    datetime last_login_at "最終ログイン日時"
  }
  t_access_logs {
    bigint log_id PK "ログ ID"
    varchar tenant_code FK "テナントコード"
    datetime accessed_at "日時"
    char session_hash "セッションの印（セッション ID の SHA-256 の先頭。訪問ごとに数えるため。元の ID には戻せない）"
    varchar user_id "ユーザーID（ユーザーを削除しても残すので、外部キーにしない）"
    varchar role_code "そのときの立場コード"
    varchar idp_code "ログインに使った ID サービスコード"
    varchar event_type "種類（LOGIN / VIEW / CHANGE）"
    varchar http_method "HTTP のメソッド"
    varchar path_pattern "画面（URL の形。/students/{studentCode} のように、学籍番号などの値は入れない）"
    smallint http_status "HTTP の状態コード"
  }
```

#### 出席（属性・学生・講義・履修）

この図では t_tenants への線を省いている（どの表も tenant_code で t_tenants を参照する）。t_users はキーだけを書いている。

```mermaid
erDiagram
  t_attribute_nodes |o--o{ t_attribute_nodes : "parent_node_code"
  t_attribute_values ||--o{ t_attribute_nodes : "value_code"
  t_attribute_values |o--o{ t_student_attributes : "attr_01〜10"
  t_students ||--o{ t_student_attributes : "student_code"
  t_attribute_values |o--o{ t_lecture_attributes : "attr_01〜10"
  t_lectures ||--o{ t_lecture_attributes : "lecture_code"
  t_lectures ||--o{ t_lecture_instructors : "lecture_code"
  t_users ||--o{ t_lecture_instructors : "user_id"
  t_lectures ||--o{ t_lecture_periods : "lecture_code"
  t_lecture_attributes ||--o{ t_enrollments : "lecture_code, fiscal_year"
  t_student_attributes ||--o{ t_enrollments : "student_code, fiscal_year"
  t_enrollments ||--o{ t_attendances : "student_code, lecture_code"
  t_lecture_periods ||--o{ t_attendances : "lecture_code, lecture_date, period_no"
  t_attendance_statuses ||--o{ t_attendances : "status_code"
  t_attribute_definitions {
    varchar tenant_code PK,FK "テナントコード"
    varchar target_type PK "対象の種類（STUDENT / LECTURE）"
    tinyint attr_no PK "属性番号"
    varchar attr_name "属性名"
    tinyint value_set_no "選択肢の属性番号"
    tinyint display_order "表示順"
  }
  t_attribute_values {
    varchar tenant_code PK,FK "テナントコード"
    varchar value_code PK "選択肢コード"
    tinyint value_set_no "選択肢の属性番号"
    varchar value_name "選択肢名"
    smallint display_order "表示順"
  }
  t_attribute_nodes {
    varchar tenant_code PK,FK "テナントコード"
    varchar node_code PK "ノードコード"
    varchar parent_node_code FK "親ノードコード（最上位は NULL）"
    varchar value_code FK "選択肢コード"
    smallint display_order "表示順（兄弟の中での順）"
  }
  t_students {
    varchar tenant_code PK,FK "テナントコード"
    varchar student_code PK "学籍番号"
    varchar family_name "氏名（姓）"
    varchar given_name "氏名（名）"
    varchar family_name_kana "氏名（姓のフリガナ）"
    varchar given_name_kana "氏名（名のフリガナ）"
    varchar note "備考（改行を使える。なければ NULL）"
  }
  t_student_attributes {
    varchar tenant_code PK,FK "テナントコード"
    varchar student_code PK,FK "学籍番号"
    smallint fiscal_year PK "年度（年度を管理しないテナントは 0）"
    varchar attr_01_10 FK "属性の値（attr_01〜attr_10）"
  }
  t_lectures {
    varchar tenant_code PK,FK "テナントコード"
    varchar lecture_code PK "講義コード"
    varchar lecture_name "講義名"
    varchar note "備考（改行を使える。なければ NULL）"
  }
  t_lecture_attributes {
    varchar tenant_code PK,FK "テナントコード"
    varchar lecture_code PK,FK "講義コード"
    smallint fiscal_year PK "年度（年度を管理しないテナントは 0）"
    varchar attr_01_10 FK "属性の値（attr_01〜attr_10）"
  }
  t_users {
    varchar tenant_code PK,FK "テナントコード"
    varchar user_id PK "ユーザーID"
    varchar role_code FK "立場コード"
  }
  t_lecture_instructors {
    varchar tenant_code PK,FK "テナントコード"
    varchar lecture_code PK,FK "講義コード"
    varchar user_id PK,FK "ユーザーID"
  }
  t_lecture_periods {
    varchar tenant_code PK,FK "テナントコード"
    varchar lecture_code PK,FK "講義コード"
    date lecture_date PK "実施日"
    tinyint period_no PK "時限"
  }
  t_enrollments {
    varchar tenant_code PK,FK "テナントコード"
    varchar student_code PK,FK "学籍番号"
    varchar lecture_code PK,FK "講義コード"
    smallint fiscal_year FK "年度（年度を管理しないテナントは 0）"
    date enrolled_on "履修登録日"
  }
  t_attendance_statuses {
    varchar tenant_code PK,FK "テナントコード"
    char status_code PK "出席区分コード"
    varchar status_name "出席区分名"
    boolean counts_as_required "出席すべき時限に数える"
    boolean counts_as_attended "出席として数える"
    boolean counts_as_absent "欠席として数える"
    boolean counts_as_late "遅刻として数える"
    boolean counts_as_early "早退として数える"
    boolean counts_as_unrecorded "未入力として扱う"
    char display_color "表示色（#RRGGBB。NULL は色なし）"
    tinyint display_order "表示順"
  }
  t_attendances {
    varchar tenant_code PK,FK "テナントコード"
    varchar lecture_code PK,FK "講義コード"
    date lecture_date PK,FK "実施日"
    tinyint period_no PK,FK "時限"
    varchar student_code PK,FK "学籍番号"
    char status_code FK "出席区分コード"
    datetime recorded_at "記録日時"
  }
```
<!-- er:end -->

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
