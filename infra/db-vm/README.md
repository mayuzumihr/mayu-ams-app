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
infra/db-vm/05_backup.sh        # バックアップ（スナップショットのスケジュール、mysqldump を Cloud Storage へ）
infra/db-vm/06_demo_reset.sh    # デモ用のテナント（DEMO）のデータを入れ、毎日元に戻すタイマー
infra/db-vm/07_demo_google.sh   # （任意）DEMO に Google のログインを足す（実演用。下の説明を参照）
```

`04` の最後に、スキーマを適用する方法（IAP トンネル + `mysql`）が表示される。

## バックアップ（`05_backup.sh`）

二重に取る。保存の日数や時刻は `config.sh` の「バックアップ」の欄。

| | スナップショット | ダンプ |
|---|---|---|
| 対象 | データ用ディスク `ams-db-data` | DB `mayu_ams_app`（`mysqldump`） |
| いつ | 毎日 3:00（日本時間） | 毎日 2:00（日本時間。VM の systemd タイマー `ams-db-backup.timer`） |
| 保存 | 7 日 | 30 日（Cloud Storage `gs://mayu-ams-proto-stg-db-backup/mysqldump/`） |
| 戻し方 | ディスクごと（VM ごと作り直すとき） | 表・行の単位でも（間違えて消したデータを戻すとき） |

- スナップショットは MySQL を止めずに取る（クラッシュ整合。戻したあと、起動時に InnoDB が自動で回復する）
- ダンプは `--single-transaction` でアプリを止めずに取る。最後まで書けたものだけを送る
- VM のサービスアカウントは、バケットにオブジェクトを**作るだけ**（読む・消すはできない）
- ダンプには学生の情報が入る。バケットは公開できない設定（公開アクセスの防止）にしてある

確認：

```bash
gcloud --project=mayu-ams-proto-stg compute snapshots list --filter="sourceDisk~ams-db-data"
gcloud --project=mayu-ams-proto-stg storage ls -l gs://mayu-ams-proto-stg-db-backup/mysqldump/
# VM で：直近の結果と、次に動く時刻
systemctl status ams-db-backup.service; systemctl list-timers ams-db-backup.timer
```

ダンプから戻す（Cloud Shell で。戻し先の表の中身は置き換わる）：

```bash
gcloud --project=mayu-ams-proto-stg storage cp gs://mayu-ams-proto-stg-db-backup/mysqldump/<ファイル名> .
gcloud --project=mayu-ams-proto-stg compute scp <ファイル名> ams-db:~ --zone=asia-northeast1-b --tunnel-through-iap
# VM で（MySQL のダンプは表ごとに DROP → CREATE → INSERT する）
zcat ~/<ファイル名> | sudo mysql mayu_ams_app && rm ~/<ファイル名>
```

## スキーマの変更を当てる（`apply_patch.sh`）

`db/schema-mysql84.sql` を変えたときは、同じ内容の SQL を `db/patches/` に置き、作成済みの DB に当てる（どの SQL も何度流してもよい）。

```bash
infra/db-vm/apply_patch.sh db/patches/2026-12-16-access-logs.sql
```

## デモ用のテナントのリセット（`06_demo_reset.sh`）

ポートフォリオとして公開するデモ（ログイン画面 `/login/DEMO`、権限レベルごとのボタン）のデータを、毎日元に戻す。

- データは `db/demo-data.sql`（すべて架空）。DEMO テナントの行だけを消して入れ直す（ほかのテナントには触れない）
- 毎日 4:00（日本時間。`config.sh` の `DEMO_RESET_TIME_JST`）に VM の systemd タイマー `ams-demo-reset.timer` で流す
- 1 つのトランザクションで流すので、失敗すれば何も変わらない
- `db/demo-data.sql` を直したら、`06` を実行し直す（VM の SQL が新しくなり、すぐに 1 回流す）
- 方式 DEMO がまだない DB には、先に `db/patches/2026-12-16-demo-idp-type.sql` を流す（`06` が流す）

確認（VM で）：

```bash
systemctl status ams-demo-reset.service; systemctl list-timers ams-demo-reset.timer
```

- リセットのあとに、VM にだけ置く `/usr/local/share/ams/demo-local.sql`（`07` が作る）があれば、それも流す

自動実行の有効・無効の切り替え（`demo_reset_timer.sh`。時刻は変えない）：

```bash
infra/db-vm/demo_reset_timer.sh status    # 有効か、前回・次回の実行、最近の結果
infra/db-vm/demo_reset_timer.sh disable   # 止める（訪問者の変更が元に戻らなくなる）
infra/db-vm/demo_reset_timer.sh enable    # 再開する（止めているあいだに時刻を過ぎていれば、すぐに 1 回流れる）
infra/db-vm/demo_reset_timer.sh run-now   # 有効・無効に関係なく、今すぐ 1 回流す
```

- 時刻を変えるときは、`config.sh` の `DEMO_RESET_TIME_JST` を直して `06` を実行する（VM のファイルを手で直すと、次の `06` で上書きされる）
- `06` を実行し直すと、タイマーは有効に戻る

## デモ用のテナントの Google のログイン（`07_demo_google.sh`。実演用）

面接などで、Google アカウントでのシングルサインオンを実演するための設定。DEMO のログイン画面に「Google（登録したアカウントだけ）」のボタンを足し、
自分の Google アカウントを DEMO のユーザー（既定は `demo.admin`。レベル 1）に結び付ける。登録していないアカウントは「利用できません」になる。

- OAuth クライアントは `config.sh` の `DEMO_GOOGLE_CLIENT_FROM`（`NEEC/GOOGLE`）の行のものを使い回す（組織のドメイン hd の制限は付けない）
- メールアドレスとアカウント ID はリポジトリに書かない。VM の `/usr/local/share/ams/demo-local.sql`（root だけが読める）に置き、毎晩のリセットのあとに流し直す
- DEMO の管理者でログインした人は、ユーザー管理の画面と CSV で結び付けの値を見られる。そのため、初回のログインのあとに `pin` で
  メールアドレスを消し、Google のアカウント ID（数字）だけにする
- デモ用のユーザーのログインの登録は、画面から消せない（訪問者が実演の結び付けを消せない）

```bash
infra/db-vm/06_demo_reset.sh                       # 先に（2026-12-17 以降の版。リセットのあとに demo-local.sql を流す）
infra/db-vm/07_demo_google.sh link you@example.com # Google のボタンを足し、メールアドレスで結び付ける
# OAuth クライアントの「承認済みのリダイレクト URI」に https://<Cloud Run の URL>/login/oauth2/code/DEMO.GOOGLE を足す
# その Google アカウントで <Cloud Run の URL>/login/DEMO の「Google」から 1 回ログインする
infra/db-vm/07_demo_google.sh pin                  # メールアドレスを消し、アカウント ID だけにする
infra/db-vm/07_demo_google.sh remove               # やめるとき（ボタンと結び付けを消す）
```

OAuth の同意画面が「テスト中」のときは、そのアカウントがテストユーザーに入っている必要がある（NEEC でログインできているアカウントなら入っている）。

## メモ

- VM には削除保護（`--deletion-protection`）を付けている。消すときは先に解除する
- root は `auth_socket` 認証。VM に SSH して `sudo mysql` で入る
  - SSH: `gcloud compute ssh ams-db --zone=asia-northeast1-b --tunnel-through-iap`
- タイムゾーンは `+09:00`（ローカルの Dev Container と同じ JST）
- アプリ用ユーザーには DDL の権限（CREATE / ALTER / DROP など）も付けている。スキーマを当てるため。本番では DDL 用とアプリ用に分けたい
- MySQL の APT 設定パッケージ（`mysql-apt-config`）に入っている署名鍵の期限は 2027-10-23。それまでに `config.sh` の版と SHA-256 を更新すること
