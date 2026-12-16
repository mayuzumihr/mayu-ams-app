#!/usr/bin/env bash
# 手順 7（任意）: デモ用のテナント（DEMO）に「Google」のボタンを足し、自分の Google アカウントでログインできるようにする（実演用）
#
#   1. infra/db-vm/07_demo_google.sh link <メールアドレス> [DEMO のユーザー ID]
#        DEMO に Google のボタンを足し、そのメールアドレスの Google アカウントを、DEMO のユーザー
#        （既定は config.sh の DEMO_GOOGLE_USER = demo.admin）に結び付ける
#   2. その Google アカウントで <Cloud Run の URL>/login/DEMO から 1 回ログインする
#   3. infra/db-vm/07_demo_google.sh pin
#        結び付けを、メールアドレスから Google のアカウント ID（数字）に置き換え、メールアドレスを DB と VM から消す
#        （DEMO の管理者でログインした人は、ユーザー管理の画面で結び付けの値を見られるため）
#   やめるとき: infra/db-vm/07_demo_google.sh remove（Google のボタンと結び付けを消す）
#
# 設定は VM の /usr/local/share/ams/demo-local.sql（root だけが読める）に置き、毎晩のリセット（06_demo_reset.sh）のあとに流し直す。
# メールアドレスやアカウント ID はリポジトリに書かない。先に 06_demo_reset.sh を（2026-12-17 以降の版で）実行しておくこと
set -euo pipefail
usage() { echo "使い方: $0 link <メールアドレス> [DEMO のユーザー ID] | pin | remove" >&2; exit 1; }
MODE=${1:-}
EMAIL=""
case "$MODE" in
  link)
    EMAIL=${2:-}
    # SQL に埋め込むので、引用符などが入らない形だけを通す
    [[ "$EMAIL" =~ ^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$ ]] || { echo "メールアドレスの形が正しくありません" >&2; usage; }
    ;;
  pin|remove) ;;
  *) usage ;;
esac
cd "$(dirname "$0")"
source ./config.sh
USER_ID=${3:-$DEMO_GOOGLE_USER}
[[ "$USER_ID" =~ ^[A-Za-z0-9._-]{1,30}$ ]] || { echo "ユーザー ID の形が正しくありません: $USER_ID" >&2; exit 1; }
[[ "$DEMO_GOOGLE_CLIENT_FROM" =~ ^[A-Za-z0-9_]+/[A-Za-z0-9_]+$ ]] || { echo "DEMO_GOOGLE_CLIENT_FROM の形が正しくありません" >&2; exit 1; }
preflight

log "VM で $MODE を実行する"
g compute scp remote/demo_google.sh "$VM_NAME:/tmp/" --zone="$ZONE" --tunnel-through-iap
ssh_vm --command="sudo \
  AMS_DB_NAME='$DB_NAME' MODE='$MODE' EMAIL='$EMAIL' USER_ID='$USER_ID' CLIENT_FROM='$DEMO_GOOGLE_CLIENT_FROM' \
  bash /tmp/demo_google.sh; rc=\$?; rm -f /tmp/demo_google.sh; exit \$rc"

log "完了"
case "$MODE" in
  link) cat <<EOM

次に:
  1. OAuth クライアント（Google Cloud コンソール「API とサービス → 認証情報」）の「承認済みのリダイレクト URI」に、
     使う URL ごとに次を足す（まだなら）:
       https://<Cloud Run の URL>/login/oauth2/code/DEMO.GOOGLE
  2. その Google アカウントで <Cloud Run の URL>/login/DEMO の「Google」から 1 回ログインする
  3. $0 pin を実行して、メールアドレスを消す
EOM
  ;;
esac
