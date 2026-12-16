#!/usr/bin/env bash
# VM 上で root として実行する（07_demo_google.sh から呼ばれる）
#   MODE=link   : DEMO に Google のボタンを足し、EMAIL のアカウントを USER_ID に結び付ける設定を作って流す
#   MODE=pin    : 初回のログインで結び付いたアカウント ID だけの設定に置き換える（メールアドレスを消す）
#   MODE=remove : 設定を消し、DEMO の Google のボタンと結び付けを消す
# 設定は /usr/local/share/ams/demo-local.sql。毎晩のリセット（ams-demo-reset.service）のあとにも流す
set -euo pipefail
: "${AMS_DB_NAME:?}" "${MODE:?}" "${USER_ID:?}" "${CLIENT_FROM:?}"
[ "$(id -u)" -eq 0 ] || { echo "root で実行してください" >&2; exit 1; }
LOCAL_SQL=/usr/local/share/ams/demo-local.sql
SERVICE=/etc/systemd/system/ams-demo-reset.service
q() { mysql --default-character-set=utf8mb4 -N -B "$AMS_DB_NAME" -e "$1"; }

# 07_demo_google.sh で形を確かめているが、SQL に埋め込むので VM でももう一度確かめる
[[ "$USER_ID" =~ ^[A-Za-z0-9._-]{1,30}$ ]] || { echo "ユーザー ID の形が正しくありません" >&2; exit 1; }
[[ "$CLIENT_FROM" =~ ^([A-Za-z0-9_]+)/([A-Za-z0-9_]+)$ ]] || { echo "CLIENT_FROM の形が正しくありません" >&2; exit 1; }
FROM_TENANT=${BASH_REMATCH[1]}
FROM_IDP=${BASH_REMATCH[2]}
grep -q demo-local.sql "$SERVICE" 2>/dev/null \
  || { echo "毎晩のリセットが古い版です。先に infra/db-vm/06_demo_reset.sh を実行してください" >&2; exit 1; }

# 設定の SQL を書く（$1 = t_user_identities の match_value と idp_subject と linked_at の SQL の値）
write_sql() {
  umask 077
  cat > "$LOCAL_SQL.new" <<SQL
-- 07_demo_google.sh が作った、VM にだけ置く設定（リポジトリには入れない）。毎晩のリセットのあとに流す
-- DEMO に Google のボタン（OAuth クライアントは $FROM_TENANT/$FROM_IDP のもの。組織のドメインの制限なし）を足し、$USER_ID に結び付ける
START TRANSACTION;
DELETE FROM t_user_identities WHERE tenant_code = 'DEMO' AND idp_code = 'GOOGLE';
DELETE FROM t_tenant_idps WHERE tenant_code = 'DEMO' AND idp_code = 'GOOGLE';
INSERT INTO t_tenant_idps (tenant_code, idp_code, idp_type, idp_name, display_order, issuer_uri, client_id,
    client_secret_name, scopes, subject_claim, match_type, match_claim, settings)
  SELECT 'DEMO', 'GOOGLE', idp_type, 'Google（登録したアカウントだけ）', 1, issuer_uri, client_id,
         client_secret_name, scopes, subject_claim, 'CLAIM', 'email', JSON_OBJECT('require_email_verified', TRUE)
  FROM t_tenant_idps WHERE tenant_code = '$FROM_TENANT' AND idp_code = '$FROM_IDP';
INSERT INTO t_user_identities (tenant_code, user_id, idp_code, match_value, idp_subject, linked_at)
  VALUES ('DEMO', '$USER_ID', 'GOOGLE', $1);
COMMIT;
SQL
  mv "$LOCAL_SQL.new" "$LOCAL_SQL"
  chmod 600 "$LOCAL_SQL"
}

case "$MODE" in
  link)
    : "${EMAIL:?}"
    [[ "$EMAIL" =~ ^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$ ]] || { echo "メールアドレスの形が正しくありません" >&2; exit 1; }
    [ "$(q "SELECT COUNT(*) FROM t_tenant_idps WHERE tenant_code = '$FROM_TENANT' AND idp_code = '$FROM_IDP' AND idp_type = 'GOOGLE'")" = 1 ] \
      || { echo "OAuth クライアントを使い回す行（$FROM_TENANT/$FROM_IDP。種類 GOOGLE）がありません" >&2; exit 1; }
    [ "$(q "SELECT COUNT(*) FROM t_users WHERE tenant_code = 'DEMO' AND user_id = '$USER_ID'")" = 1 ] \
      || { echo "DEMO にユーザー $USER_ID がいません（06_demo_reset.sh を実行しましたか）" >&2; exit 1; }
    write_sql "'$EMAIL', NULL, NULL"
    ;;
  pin)
    SUBJECT=$(q "SELECT idp_subject FROM t_user_identities WHERE tenant_code = 'DEMO' AND idp_code = 'GOOGLE' AND user_id = '$USER_ID'")
    if [ -z "$SUBJECT" ] || [ "$SUBJECT" = NULL ]; then
      echo "まだ結び付いていません。先に Google のアカウントで /login/DEMO から 1 回ログインしてください" >&2; exit 1
    fi
    [[ "$SUBJECT" =~ ^[A-Za-z0-9._-]{1,255}$ ]] || { echo "アカウント ID の形が想定と違います" >&2; exit 1; }
    write_sql "NULL, '$SUBJECT', NOW()"
    ;;
  remove)
    rm -f "$LOCAL_SQL"
    q "START TRANSACTION;
       DELETE FROM t_user_identities WHERE tenant_code = 'DEMO' AND idp_code = 'GOOGLE';
       DELETE FROM t_tenant_idps WHERE tenant_code = 'DEMO' AND idp_code = 'GOOGLE';
       COMMIT;"
    echo "DEMO の Google のボタンと結び付けを消しました"
    exit 0
    ;;
  *) echo "MODE が正しくありません: $MODE" >&2; exit 1 ;;
esac

mysql --default-character-set=utf8mb4 "$AMS_DB_NAME" < "$LOCAL_SQL"
echo "設定を流しました（$MODE）: $LOCAL_SQL"
q "SELECT CONCAT('DEMO の Google のボタン: ', COUNT(*), ' 件') FROM t_tenant_idps WHERE tenant_code = 'DEMO' AND idp_code = 'GOOGLE';
   SELECT CONCAT('結び付け: ', user_id, IF(match_value IS NULL, '（メールアドレスなし）', '（メールアドレスで照合を待っている）'))
     FROM t_user_identities WHERE tenant_code = 'DEMO' AND idp_code = 'GOOGLE'"
