-- 作成済みの DB に、アクセスログの表を足す。db/schema-mysql84.sql の 2026-12-16 の変更と同じ内容。
-- 何度流してもよい（表があれば何もしない）。流し方は infra/db-vm/apply_patch.sh
CREATE TABLE IF NOT EXISTS `t_access_logs` (
  `log_id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT 'ログ ID',
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `accessed_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '日時',
  `session_hash` char(16) DEFAULT NULL COMMENT 'セッションの印（セッション ID の SHA-256 の先頭。訪問ごとに数えるため。元の ID には戻せない）',
  `user_id` varchar(30) DEFAULT NULL COMMENT 'ユーザーID（ユーザーを削除しても残すので、外部キーにしない）',
  `role_code` varchar(20) DEFAULT NULL COMMENT 'そのときの立場コード',
  `idp_code` varchar(30) DEFAULT NULL COMMENT 'ログインに使った ID サービスコード',
  `event_type` varchar(10) NOT NULL COMMENT '種類（LOGIN / VIEW / CHANGE）',
  `http_method` varchar(10) NOT NULL COMMENT 'HTTP のメソッド',
  `path_pattern` varchar(200) NOT NULL COMMENT '画面（URL の形。/students/{studentCode} のように、学籍番号などの値は入れない）',
  `http_status` smallint unsigned NOT NULL COMMENT 'HTTP の状態コード',
  PRIMARY KEY (`log_id`),
  KEY `idx_access_logs_time` (`tenant_code`,`accessed_at`),
  CONSTRAINT `fk_access_logs_tenants` FOREIGN KEY (`tenant_code`) REFERENCES `t_tenants` (`tenant_code`),
  CONSTRAINT `chk_access_logs_event_type` CHECK (`event_type` IN ('LOGIN','VIEW','CHANGE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='アクセスログ';
