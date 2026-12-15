#!/usr/bin/env bash
# Dev Container で、開発用（local プロファイル）にアプリを起動する。
# DB は Dev Container の MySQL 8.4（compose.yaml の db）。接続情報は compose.yaml の環境変数（DB_*）を使う。
# ログインは開発用のログイン（application-local.yaml の ams.local のユーザーとしてログインしたことにする）。
# ブラウザーで http://localhost:8080/ を開く（VS Code がポートを転送する）
set -euo pipefail
cd "$(dirname "$0")"
: "${DB_HOST:?DB_HOST がありません（Dev Container の中で実行してください）}"
exec ./mvnw spring-boot:run -Dspring-boot.run.profiles=local
