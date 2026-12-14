#!/usr/bin/env bash
# Cloud Shell 環境の棚卸しスクリプト
# 使い方: bash cloudshell_inventory.sh > inventory.txt 2>&1
# パスワード・トークン類は出力しない（環境変数はキー名のみ、値はマスク）

# gcloud の確認プロンプト（API 有効化など）を出さず、既定値（No）で進める
export CLOUDSDK_CORE_DISABLE_PROMPTS=1

sec() { echo; echo "===== $1 ====="; }
# 1コマンド最大60秒。入力待ちやハングでも先に進む
run() { echo "\$ $*"; timeout 60 "$@" < /dev/null 2>&1 | head -n 200; }

sec "OS / シェル"
run cat /etc/os-release
echo "SHELL=$SHELL"; echo "HOME=$HOME"
run df -h "$HOME"

sec "言語・ビルドツールのバージョン"
for c in java javac mvn gradle node npm python3 go docker kubectl terraform git gh; do
  if command -v "$c" >/dev/null 2>&1; then
    echo "--- $c ($(command -v "$c"))"
    case "$c" in
      java|javac) "$c" -version 2>&1 | head -n 3 ;;
      go) go version ;;
      kubectl) kubectl version --client 2>&1 | head -n 2 ;;
      *) "$c" --version 2>&1 | head -n 2 ;;
    esac
  else
    echo "--- $c: なし"
  fi
done
[ -d "$HOME/.sdkman" ] && { sec "SDKMAN"; ls "$HOME/.sdkman/candidates"/* 2>/dev/null; }
run update-alternatives --list java

sec "gcloud"
run gcloud --version
run gcloud config list
run gcloud config configurations list
run gcloud auth list

sec "Cloud Shell のカスタマイズ（ユーザーが追加したもの）"
for f in .customize_environment .bashrc .bash_profile .profile .gitconfig .m2/settings.xml .gradle/gradle.properties; do
  if [ -f "$HOME/$f" ]; then
    echo "--- ~/$f"
    # パスワード・トークンらしき行はマスク
    sed -E 's/((password|passwd|token|secret|key)[^=:]*[=:]).*/\1 ****MASKED****/I' "$HOME/$f"
  fi
done

sec "環境変数（キー名のみ）"
env | cut -d= -f1 | sort

sec "ホーム直下と Git リポジトリ"
run ls -la "$HOME"
find "$HOME" -maxdepth 3 -name .git -type d 2>/dev/null | while read -r g; do
  d=$(dirname "$g"); echo "--- $d"
  git -C "$d" remote -v; git -C "$d" branch --show-current; git -C "$d" status -s | head -n 20
done

sec "Spring Boot プロジェクトのバージョン情報"
find "$HOME" -maxdepth 4 \( -name pom.xml -o -name build.gradle -o -name build.gradle.kts \) 2>/dev/null | while read -r p; do
  echo "--- $p"
  grep -E 'spring-boot|<java.version>|sourceCompatibility|languageVersion|mariadb|mysql|postgresql|flyway|liquibase' "$p" | head -n 20
done

sec "GCP リソース（現在のプロジェクト）"
run gcloud services list --enabled --format="value(config.name)"
run gcloud compute instances list
run gcloud compute firewall-rules list --format="table(name,network,sourceRanges.list(),allowed[].map().firewall_rule().list())"
run gcloud run services list
run gcloud sql instances list
run gcloud artifacts repositories list
run gcloud secrets list --format="value(name)"
run gcloud iam service-accounts list
run gcloud builds triggers list

sec "Docker（Cloud Shell 内）"
run docker images
run docker ps -a

echo; echo "===== 完了 ====="
