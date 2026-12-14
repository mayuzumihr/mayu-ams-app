#!/usr/bin/env bash
# VM 上で root として実行する（03_install_mysql.sh から呼ばれる）
# 何度実行してもよい
set -euo pipefail
: "${MYSQL_APT_CONFIG_VERSION:?}" "${MYSQL_APT_CONFIG_SHA256:?}" "${MYSQL_SERIES:?}" "${DB_TIME_ZONE:?}" "${DATA_DISK_DEVICE:?}"
[ "$(id -u)" -eq 0 ] || { echo "root で実行してください" >&2; exit 1; }

export DEBIAN_FRONTEND=noninteractive
DEV="/dev/disk/by-id/google-$DATA_DISK_DEVICE"
MNT=/mnt/disks/mysql
DATADIR=/var/lib/mysql

log() { printf '\n--> %s\n' "$*"; }

# ---------------------------------------------------------------------
log "データ用ディスクを $MNT にマウントし、$MNT/data を $DATADIR に bind mount"
# ディスク直下には lost+found ができるため、サブディレクトリーを datadir にする
[ -e "$DEV" ] || { echo "データ用ディスク $DEV が見つかりません" >&2; exit 1; }
if ! blkid "$DEV" >/dev/null 2>&1; then
  echo "フォーマットします（初回のみ）"
  mkfs.ext4 -q -m 0 -E lazy_itable_init=0,lazy_journal_init=0,discard "$DEV"
fi
UUID=$(blkid -s UUID -o value "$DEV")
mkdir -p "$MNT"
grep -q "UUID=$UUID" /etc/fstab || echo "UUID=$UUID $MNT ext4 discard,defaults,nofail 0 2" >> /etc/fstab
mountpoint -q "$MNT" || mount "$MNT"

# パッケージより先に mysql ユーザーを作り、datadir の所有者にしておく
getent group mysql >/dev/null || groupadd --system mysql
id mysql >/dev/null 2>&1 || useradd --system --gid mysql --home-dir /nonexistent --shell /usr/sbin/nologin mysql
mkdir -p "$MNT/data" "$DATADIR"
chown mysql:mysql "$MNT/data"; chmod 750 "$MNT/data"
grep -q " $DATADIR none bind" /etc/fstab \
  || echo "$MNT/data $DATADIR none bind,nofail,x-systemd.requires-mounts-for=$MNT 0 0" >> /etc/fstab
systemctl daemon-reload
mountpoint -q "$DATADIR" || mount "$DATADIR"
findmnt "$DATADIR"

# ディスクがマウントされていないときに MySQL がブートディスク上で起動しないようにする
mkdir -p /etc/systemd/system/mysql.service.d
cat > /etc/systemd/system/mysql.service.d/10-ams-datadir.conf <<EOF
[Unit]
RequiresMountsFor=$DATADIR
EOF
systemctl daemon-reload

# ---------------------------------------------------------------------
log "スワップ（メモリ 2GB 未満の VM のみ。メモリ不足で MySQL が強制終了されるのを防ぐ）"
MEM_MB=$(awk '/^MemTotal:/ {print int($2/1024)}' /proc/meminfo)
echo "メモリ: ${MEM_MB}MB"
if [ "$MEM_MB" -lt 2048 ] && ! swapon --show=NAME --noheadings | grep -q '^/swapfile$'; then
  [ -f /swapfile ] || { fallocate -l 1G /swapfile; chmod 600 /swapfile; mkswap /swapfile; }
  swapon /swapfile
  grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
  echo 'vm.swappiness = 10' > /etc/sysctl.d/90-ams-swap.conf
  sysctl -q -p /etc/sysctl.d/90-ams-swap.conf
fi
swapon --show

# ---------------------------------------------------------------------
log "MySQL 公式 APT リポジトリ（$MYSQL_SERIES）"
apt-get update -q
apt-get install -y -q lsb-release gnupg wget ca-certificates
if [ ! -f /usr/share/keyrings/mysql-apt-config.gpg ] || ! grep -rqs "$MYSQL_SERIES" /etc/apt/sources.list.d/; then
  DEB=/tmp/mysql-apt-config.deb
  wget -q -O "$DEB" "https://dev.mysql.com/get/mysql-apt-config_${MYSQL_APT_CONFIG_VERSION}_all.deb"
  echo "$MYSQL_APT_CONFIG_SHA256  $DEB" | sha256sum -c -
  echo "mysql-apt-config mysql-apt-config/select-server select $MYSQL_SERIES" | debconf-set-selections
  echo "mysql-apt-config mysql-apt-config/select-product select Ok" | debconf-set-selections
  dpkg -i "$DEB"
  rm -f "$DEB"
fi
apt-get update -q

# ---------------------------------------------------------------------
log "MySQL Server のインストール"
# 非対話で入れると root は auth_socket（VM 上の sudo mysql でのみ入れる）になる
apt-get install -y -q mysql-server
mysqld --version

# ---------------------------------------------------------------------
log "設定ファイル"
cat > /etc/mysql/mysql.conf.d/zz-ams.cnf <<EOF
# mayu-ams-app 用の設定（infra/db-vm/remote/install_mysql.sh が生成）
[mysqld]
# 外部 IP がなく、ファイアウォールで IAP と VPC 内だけに絞っている
bind-address         = 0.0.0.0
character-set-server = utf8mb4
collation-server     = utf8mb4_0900_ai_ci
default-time-zone    = '$DB_TIME_ZONE'
# X Protocol（33060）は使わない
mysqlx               = OFF
EOF
if [ "$MEM_MB" -lt 2048 ]; then
  cat >> /etc/mysql/mysql.conf.d/zz-ams.cnf <<'EOF'

# --- メモリ 2GB 未満の VM 向け（e2-micro など） ---
innodb_buffer_pool_size = 128M
max_connections         = 50
# performance_schema は常に数百 MB を使うので止める（性能の詳しい調査はできなくなる）
performance_schema      = OFF
EOF
fi
systemctl enable mysql
systemctl restart mysql

# ---------------------------------------------------------------------
log "確認"
mysql -NBe "SELECT CONCAT('version=', VERSION(), '  datadir=', @@datadir, '  time_zone=', @@global.time_zone, '  collation=', @@collation_server, '  now=', NOW())"
ss -ltnp | grep -E ':3306\b' || { echo "3306 で待ち受けていません" >&2; exit 1; }
df -h "$MNT"
