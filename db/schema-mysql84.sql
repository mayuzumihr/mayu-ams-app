-- =====================================================================
-- mayu-ams-app スキーマ（MySQL 8.4 用）
--
-- 元: old-schema.sql（MariaDB 11.8 のダンプ）を MySQL 8.4 向けに手直ししたもの。
-- 主な変更点:
--   * 外部キーの参照先が先に作られるよう、テーブルを依存順に並べ替えた（FOREIGN_KEY_CHECKS=0 に頼らない）
--   * DROP TABLE と MariaDB 固有の /*M!...*/ 記述を削除
--   * 整数型の表示幅（int(11) など）を削除。真偽値の tinyint(1) は BOOLEAN と書く（実体は同じ tinyint(1)）
--   * current_timestamp() → CURRENT_TIMESTAMP
--   * t_tenant_idps.settings: longtext + CHECK(json_valid) → JSON 型
--   * SPRING_SESSION 系: MariaDB 専用の照合順序 utf8mb4_uca1400_ai_ci → utf8mb4_0900_ai_ci
--     （列定義は Spring Session JDBC の schema-mysql.sql と同じ）
--   * chk_tenant_idps_claim の比較に括弧を付けて意味を明確にした（結果は同じ）
--   * t_tenant_idp_types の決まった値（6 行）を INSERT で入れる（ダンプは表の定義だけだったので抜けていた。2026-12-15）
--   * t_tenant_idp_types にデモ用の方式 DEMO を足した（ポートフォリオのデモ用のテナントのログイン。2026-12-16）
--   * アクセスログの表 t_access_logs を足した（2026-12-16）
-- 業務テーブルの照合順序は元と同じ utf8mb4_unicode_ci のまま（比較・一意性の挙動を変えないため）。
-- =====================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------
-- テナント・認証
-- ---------------------------------------------------------------------

CREATE TABLE `t_tenants` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `tenant_name` varchar(100) NOT NULL COMMENT 'テナント名',
  `student_code_lengths` varchar(100) NOT NULL DEFAULT 'ALL' COMMENT '学籍番号の使える文字数（例：8,9。ALL はすべて）',
  `lecture_code_lengths` varchar(100) NOT NULL DEFAULT 'ALL' COMMENT '講義コードの使える文字数（例：8,9,10,11。ALL はすべて）',
  `lecture_period_max_value` tinyint unsigned NOT NULL DEFAULT 10 COMMENT '講義の時限の最大番号',
  `unrecorded_status_code` char(3) NOT NULL DEFAULT '000' COMMENT '未入力の出席区分コード',
  `logo_dir_name` varchar(50) DEFAULT NULL COMMENT 'ロゴのサブディレクトリー名',
  `logo_file_name` varchar(50) DEFAULT NULL COMMENT 'ロゴのファイル名',
  PRIMARY KEY (`tenant_code`),
  CONSTRAINT `chk_tenants_lecture_period_max_value` CHECK (`lecture_period_max_value` >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='テナント';

CREATE TABLE `t_tenant_idp_types` (
  `idp_type` varchar(20) NOT NULL COMMENT 'ID サービスの種類',
  `idp_type_name` varchar(50) NOT NULL COMMENT '種類の名前',
  `protocol` varchar(10) NOT NULL COMMENT '方式（OIDC / SAML / DEMO）',
  `icon_name` varchar(50) DEFAULT NULL COMMENT 'ボタンのアイコン',
  PRIMARY KEY (`idp_type`),
  CONSTRAINT `chk_tenant_idp_types_protocol` CHECK (`protocol` IN ('OIDC','SAML','DEMO'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='ID サービスの種類';

-- ID サービスの種類はどのテナントにも共通の決まった値（アプリの IdpConfig が種類ごとに処理を分ける）なので、表と一緒に入れる。
-- 元の neec-eiso-ams の db/create_tables.sql と同じ値に、デモ用の DEMO を足した（2026-12-16）。
-- DEMO は ID サービスを使わず、ボタンを押した人を決まったユーザーとしてログインさせる（ポートフォリオのデモ用のテナントだけで使う）。
--   t_tenant_idps の 1 行がボタン 1 つ。そのボタンでログインするユーザーは、t_user_identities の idp_subject を 'demo' にして結び付ける。
--   issuer_uri と client_id は使わない（NOT NULL なので、'urn:mayu-ams:demo' と 'demo' を入れる）
INSERT INTO `t_tenant_idp_types` (`idp_type`, `idp_type_name`, `protocol`, `icon_name`) VALUES
  ('GOOGLE',      'Google',                   'OIDC', 'google.svg'),
  ('MICROSOFT',   'Microsoft（Entra ID）',    'OIDC', 'microsoft.svg'),
  ('YAHOO_JAPAN', 'Yahoo! JAPAN ID',          'OIDC', 'yahoo-japan.svg'),
  ('APPLE',       'Apple',                    'OIDC', 'apple.svg'),
  ('OIDC',        'その他の OpenID Connect', 'OIDC', NULL),
  ('SAML',        'SAML（学認など）',         'SAML', NULL),
  ('DEMO',        'デモ（ID サービスなし）',  'DEMO', NULL);

CREATE TABLE `t_tenant_idps` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `idp_code` varchar(30) NOT NULL COMMENT 'ID サービスコード',
  `idp_type` varchar(20) NOT NULL COMMENT 'ID サービスの種類',
  `idp_name` varchar(100) NOT NULL COMMENT 'ボタンの表示名',
  `display_order` tinyint unsigned NOT NULL COMMENT '表示順',
  `issuer_uri` varchar(500) NOT NULL COMMENT 'issuer の URI（SAML はメタデータの URI）',
  `client_id` varchar(255) NOT NULL COMMENT 'クライアント ID',
  `client_secret_name` varchar(255) DEFAULT NULL COMMENT 'クライアントシークレットのシークレット名',
  `scopes` varchar(255) DEFAULT NULL COMMENT 'スコープ（空白区切り）',
  `subject_claim` varchar(100) NOT NULL DEFAULT 'sub' COMMENT 'アカウント ID の項目',
  `match_type` varchar(20) NOT NULL COMMENT '初回照合の方法（CLAIM / SUBJECT）',
  `match_claim` varchar(100) DEFAULT NULL COMMENT '初回照合の項目',
  `settings` json DEFAULT NULL COMMENT '追加の設定',
  PRIMARY KEY (`tenant_code`,`idp_code`),
  KEY `idx_tenant_idps_type` (`idp_type`),
  CONSTRAINT `fk_tenant_idps_tenants` FOREIGN KEY (`tenant_code`) REFERENCES `t_tenants` (`tenant_code`),
  CONSTRAINT `fk_tenant_idps_types` FOREIGN KEY (`idp_type`) REFERENCES `t_tenant_idp_types` (`idp_type`),
  CONSTRAINT `chk_tenant_idps_claim` CHECK ((`match_type` = 'CLAIM') = (`match_claim` IS NOT NULL)),
  CONSTRAINT `chk_tenant_idps_match_type` CHECK (`match_type` IN ('CLAIM','SUBJECT'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='テナントの ID サービス';

-- ---------------------------------------------------------------------
-- ユーザー
-- ---------------------------------------------------------------------

CREATE TABLE `t_user_roles` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `role_code` varchar(20) NOT NULL COMMENT '立場コード',
  `role_name` varchar(50) NOT NULL COMMENT '立場の名前',
  `permission_level` tinyint unsigned NOT NULL COMMENT '権限レベル（1〜6。小さいほど強い）',
  `manages_instructors` boolean NOT NULL DEFAULT 0 COMMENT '講義担当者を操作できる',
  `assignable_as_instructor` boolean NOT NULL COMMENT '講義を担当することができる',
  `required_attr_level_student_lists` tinyint unsigned NOT NULL DEFAULT 0 COMMENT '学生別の出席率リスト（①②）で指定する属性（attr_no 1〜この値。0 は指定なし）',
  `required_attr_level_lecture_lists` tinyint unsigned NOT NULL DEFAULT 0 COMMENT '講義別の出席率リスト（③④）で指定する属性',
  `required_attr_level_bulk_download` tinyint unsigned NOT NULL DEFAULT 0 COMMENT 'ファイル操作の出席の一括ダウンロード【講義ごと】で指定する属性（講義の attr_no）',
  `required_attr_level_bulk_download_students` tinyint unsigned NOT NULL DEFAULT 0 COMMENT 'ファイル操作の出席の一括ダウンロード【学生ごと】で指定する属性（学生の attr_no）',
  `display_order` tinyint unsigned NOT NULL COMMENT '表示順',
  PRIMARY KEY (`tenant_code`,`role_code`),
  CONSTRAINT `fk_user_roles_tenants` FOREIGN KEY (`tenant_code`) REFERENCES `t_tenants` (`tenant_code`),
  CONSTRAINT `chk_user_roles_required` CHECK (`required_attr_level_student_lists` BETWEEN 0 AND 10 AND `required_attr_level_lecture_lists` BETWEEN 0 AND 10 AND `required_attr_level_bulk_download` BETWEEN 0 AND 10 AND `required_attr_level_bulk_download_students` BETWEEN 0 AND 10),
  CONSTRAINT `chk_user_roles_level` CHECK (`permission_level` BETWEEN 1 AND 6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='立場';

CREATE TABLE `t_users` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `user_id` varchar(30) NOT NULL COMMENT 'ユーザーID',
  `role_code` varchar(20) NOT NULL COMMENT '立場コード',
  `family_name` varchar(50) NOT NULL COMMENT '氏名（姓）',
  `given_name` varchar(50) NOT NULL COMMENT '氏名（名）',
  `family_name_kana` varchar(100) DEFAULT NULL COMMENT '氏名（姓のフリガナ）',
  `given_name_kana` varchar(100) DEFAULT NULL COMMENT '氏名（名のフリガナ）',
  `short_name` varchar(50) DEFAULT NULL COMMENT '略称',
  `email` varchar(254) DEFAULT NULL COMMENT 'メールアドレス（連絡用）',
  `last_accessed_at` datetime DEFAULT NULL COMMENT '最終アクセス日時',
  PRIMARY KEY (`tenant_code`,`user_id`),
  KEY `idx_users_role` (`tenant_code`,`role_code`),
  CONSTRAINT `fk_users_roles` FOREIGN KEY (`tenant_code`, `role_code`) REFERENCES `t_user_roles` (`tenant_code`, `role_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='ユーザー';

CREATE TABLE `t_user_identities` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `user_id` varchar(30) NOT NULL COMMENT 'ユーザーID',
  `idp_code` varchar(30) NOT NULL COMMENT 'ID サービスコード',
  `match_value` varchar(254) DEFAULT NULL COMMENT '初回照合の値',
  `idp_subject` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT 'ID サービスのアカウント ID',
  `linked_at` datetime DEFAULT NULL COMMENT '結び付けた日時',
  `last_login_at` datetime DEFAULT NULL COMMENT '最終ログイン日時',
  PRIMARY KEY (`tenant_code`,`user_id`,`idp_code`),
  UNIQUE KEY `uq_user_identities_match` (`tenant_code`,`idp_code`,`match_value`),
  UNIQUE KEY `uq_user_identities_subject` (`tenant_code`,`idp_code`,`idp_subject`),
  CONSTRAINT `fk_user_identities_idps` FOREIGN KEY (`tenant_code`, `idp_code`) REFERENCES `t_tenant_idps` (`tenant_code`, `idp_code`),
  CONSTRAINT `fk_user_identities_users` FOREIGN KEY (`tenant_code`, `user_id`) REFERENCES `t_users` (`tenant_code`, `user_id`),
  CONSTRAINT `chk_user_identities_key` CHECK (`match_value` IS NOT NULL OR `idp_subject` IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='ユーザーの ID サービスのアカウント';

-- ---------------------------------------------------------------------
-- 属性
-- ---------------------------------------------------------------------

CREATE TABLE `t_attribute_definitions` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `target_type` varchar(20) NOT NULL COMMENT '対象の種類（STUDENT / LECTURE）',
  `attr_no` tinyint unsigned NOT NULL COMMENT '属性番号',
  `attr_name` varchar(50) NOT NULL COMMENT '属性名',
  `value_set_no` tinyint unsigned NOT NULL COMMENT '選択肢の属性番号',
  `display_order` tinyint unsigned NOT NULL COMMENT '表示順',
  PRIMARY KEY (`tenant_code`,`target_type`,`attr_no`),
  UNIQUE KEY `uq_attribute_definitions_values` (`tenant_code`,`target_type`,`value_set_no`),
  CONSTRAINT `fk_attribute_definitions_tenants` FOREIGN KEY (`tenant_code`) REFERENCES `t_tenants` (`tenant_code`),
  CONSTRAINT `chk_attribute_definitions_no` CHECK (`attr_no` BETWEEN 1 AND 10),
  CONSTRAINT `chk_attribute_definitions_value_no` CHECK (`value_set_no` BETWEEN 1 AND 10),
  CONSTRAINT `chk_attribute_definitions_target` CHECK (`target_type` IN ('STUDENT','LECTURE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='属性の定義';

CREATE TABLE `t_attribute_values` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `value_code` varchar(30) NOT NULL COMMENT '選択肢コード',
  `value_set_no` tinyint unsigned NOT NULL COMMENT '選択肢の属性番号',
  `value_name` varchar(100) NOT NULL COMMENT '選択肢名',
  `display_order` smallint unsigned NOT NULL COMMENT '表示順',
  PRIMARY KEY (`tenant_code`,`value_code`),
  KEY `idx_attribute_values_set` (`tenant_code`,`value_set_no`,`display_order`),
  CONSTRAINT `fk_attribute_values_tenants` FOREIGN KEY (`tenant_code`) REFERENCES `t_tenants` (`tenant_code`),
  CONSTRAINT `chk_attribute_values_no` CHECK (`value_set_no` BETWEEN 1 AND 10)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='属性の選択肢';

CREATE TABLE `t_attribute_nodes` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `node_code` varchar(100) NOT NULL COMMENT 'ノードコード',
  `parent_node_code` varchar(100) DEFAULT NULL COMMENT '親ノードコード（最上位は NULL）',
  `value_code` varchar(30) NOT NULL COMMENT '選択肢コード',
  `display_order` smallint unsigned NOT NULL COMMENT '表示順（兄弟の中での順）',
  PRIMARY KEY (`tenant_code`,`node_code`),
  UNIQUE KEY `uq_attribute_nodes_child` (`tenant_code`,`parent_node_code`,`value_code`),
  KEY `idx_attribute_nodes_value` (`tenant_code`,`value_code`),
  CONSTRAINT `fk_attribute_nodes_parent` FOREIGN KEY (`tenant_code`, `parent_node_code`) REFERENCES `t_attribute_nodes` (`tenant_code`, `node_code`),
  CONSTRAINT `fk_attribute_nodes_values` FOREIGN KEY (`tenant_code`, `value_code`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `chk_attribute_nodes_path` CHECK (`node_code` = IF(`parent_node_code` IS NULL, `value_code`, CONCAT(`parent_node_code`, '-', `value_code`)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='属性の値の木';

-- ---------------------------------------------------------------------
-- 学生
-- ---------------------------------------------------------------------

CREATE TABLE `t_students` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `student_code` varchar(30) NOT NULL COMMENT '学籍番号',
  `family_name` varchar(50) NOT NULL COMMENT '氏名（姓）',
  `given_name` varchar(50) NOT NULL COMMENT '氏名（名）',
  `family_name_kana` varchar(100) DEFAULT NULL COMMENT '氏名（姓のフリガナ）',
  `given_name_kana` varchar(100) DEFAULT NULL COMMENT '氏名（名のフリガナ）',
  `note` varchar(1000) DEFAULT NULL COMMENT '備考（改行を使える。なければ NULL）',
  PRIMARY KEY (`tenant_code`,`student_code`),
  CONSTRAINT `fk_students_tenants` FOREIGN KEY (`tenant_code`) REFERENCES `t_tenants` (`tenant_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学生';

CREATE TABLE `t_student_attributes` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `student_code` varchar(30) NOT NULL COMMENT '学籍番号',
  `fiscal_year` smallint unsigned NOT NULL COMMENT '年度（年度を管理しないテナントは 0）',
  `attr_01` varchar(30) DEFAULT NULL COMMENT '属性1',
  `attr_02` varchar(30) DEFAULT NULL COMMENT '属性2',
  `attr_03` varchar(30) DEFAULT NULL COMMENT '属性3',
  `attr_04` varchar(30) DEFAULT NULL COMMENT '属性4',
  `attr_05` varchar(30) DEFAULT NULL COMMENT '属性5',
  `attr_06` varchar(30) DEFAULT NULL COMMENT '属性6',
  `attr_07` varchar(30) DEFAULT NULL COMMENT '属性7',
  `attr_08` varchar(30) DEFAULT NULL COMMENT '属性8',
  `attr_09` varchar(30) DEFAULT NULL COMMENT '属性9',
  `attr_10` varchar(30) DEFAULT NULL COMMENT '属性10',
  PRIMARY KEY (`tenant_code`,`student_code`,`fiscal_year`),
  KEY `idx_student_attributes_attr_01` (`tenant_code`,`attr_01`),
  KEY `idx_student_attributes_attr_02` (`tenant_code`,`attr_02`),
  KEY `idx_student_attributes_attr_03` (`tenant_code`,`attr_03`),
  KEY `idx_student_attributes_attr_04` (`tenant_code`,`attr_04`),
  KEY `idx_student_attributes_attr_05` (`tenant_code`,`attr_05`),
  KEY `idx_student_attributes_attr_06` (`tenant_code`,`attr_06`),
  KEY `idx_student_attributes_attr_07` (`tenant_code`,`attr_07`),
  KEY `idx_student_attributes_attr_08` (`tenant_code`,`attr_08`),
  KEY `idx_student_attributes_attr_09` (`tenant_code`,`attr_09`),
  KEY `idx_student_attributes_attr_10` (`tenant_code`,`attr_10`),
  CONSTRAINT `fk_student_attributes_attr_01` FOREIGN KEY (`tenant_code`, `attr_01`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_student_attributes_attr_02` FOREIGN KEY (`tenant_code`, `attr_02`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_student_attributes_attr_03` FOREIGN KEY (`tenant_code`, `attr_03`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_student_attributes_attr_04` FOREIGN KEY (`tenant_code`, `attr_04`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_student_attributes_attr_05` FOREIGN KEY (`tenant_code`, `attr_05`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_student_attributes_attr_06` FOREIGN KEY (`tenant_code`, `attr_06`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_student_attributes_attr_07` FOREIGN KEY (`tenant_code`, `attr_07`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_student_attributes_attr_08` FOREIGN KEY (`tenant_code`, `attr_08`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_student_attributes_attr_09` FOREIGN KEY (`tenant_code`, `attr_09`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_student_attributes_attr_10` FOREIGN KEY (`tenant_code`, `attr_10`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_student_attributes_students` FOREIGN KEY (`tenant_code`, `student_code`) REFERENCES `t_students` (`tenant_code`, `student_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学生の属性';

-- ---------------------------------------------------------------------
-- 講義
-- ---------------------------------------------------------------------

CREATE TABLE `t_lectures` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `lecture_code` varchar(30) NOT NULL COMMENT '講義コード',
  `lecture_name` varchar(100) NOT NULL COMMENT '講義名',
  `note` varchar(1000) DEFAULT NULL COMMENT '備考（改行を使える。なければ NULL）',
  PRIMARY KEY (`tenant_code`,`lecture_code`),
  CONSTRAINT `fk_lectures_tenants` FOREIGN KEY (`tenant_code`) REFERENCES `t_tenants` (`tenant_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='講義';

CREATE TABLE `t_lecture_attributes` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `lecture_code` varchar(30) NOT NULL COMMENT '講義コード',
  `fiscal_year` smallint unsigned NOT NULL COMMENT '年度（年度を管理しないテナントは 0）',
  `attr_01` varchar(30) DEFAULT NULL COMMENT '属性1',
  `attr_02` varchar(30) DEFAULT NULL COMMENT '属性2',
  `attr_03` varchar(30) DEFAULT NULL COMMENT '属性3',
  `attr_04` varchar(30) DEFAULT NULL COMMENT '属性4',
  `attr_05` varchar(30) DEFAULT NULL COMMENT '属性5',
  `attr_06` varchar(30) DEFAULT NULL COMMENT '属性6',
  `attr_07` varchar(30) DEFAULT NULL COMMENT '属性7',
  `attr_08` varchar(30) DEFAULT NULL COMMENT '属性8',
  `attr_09` varchar(30) DEFAULT NULL COMMENT '属性9',
  `attr_10` varchar(30) DEFAULT NULL COMMENT '属性10',
  PRIMARY KEY (`tenant_code`,`lecture_code`,`fiscal_year`),
  UNIQUE KEY `uq_lecture_attributes_lecture` (`tenant_code`,`lecture_code`),
  KEY `idx_lecture_attributes_attr_01` (`tenant_code`,`attr_01`),
  KEY `idx_lecture_attributes_attr_02` (`tenant_code`,`attr_02`),
  KEY `idx_lecture_attributes_attr_03` (`tenant_code`,`attr_03`),
  KEY `idx_lecture_attributes_attr_04` (`tenant_code`,`attr_04`),
  KEY `idx_lecture_attributes_attr_05` (`tenant_code`,`attr_05`),
  KEY `idx_lecture_attributes_attr_06` (`tenant_code`,`attr_06`),
  KEY `idx_lecture_attributes_attr_07` (`tenant_code`,`attr_07`),
  KEY `idx_lecture_attributes_attr_08` (`tenant_code`,`attr_08`),
  KEY `idx_lecture_attributes_attr_09` (`tenant_code`,`attr_09`),
  KEY `idx_lecture_attributes_attr_10` (`tenant_code`,`attr_10`),
  CONSTRAINT `fk_lecture_attributes_attr_01` FOREIGN KEY (`tenant_code`, `attr_01`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_lecture_attributes_attr_02` FOREIGN KEY (`tenant_code`, `attr_02`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_lecture_attributes_attr_03` FOREIGN KEY (`tenant_code`, `attr_03`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_lecture_attributes_attr_04` FOREIGN KEY (`tenant_code`, `attr_04`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_lecture_attributes_attr_05` FOREIGN KEY (`tenant_code`, `attr_05`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_lecture_attributes_attr_06` FOREIGN KEY (`tenant_code`, `attr_06`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_lecture_attributes_attr_07` FOREIGN KEY (`tenant_code`, `attr_07`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_lecture_attributes_attr_08` FOREIGN KEY (`tenant_code`, `attr_08`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_lecture_attributes_attr_09` FOREIGN KEY (`tenant_code`, `attr_09`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_lecture_attributes_attr_10` FOREIGN KEY (`tenant_code`, `attr_10`) REFERENCES `t_attribute_values` (`tenant_code`, `value_code`),
  CONSTRAINT `fk_lecture_attributes_lectures` FOREIGN KEY (`tenant_code`, `lecture_code`) REFERENCES `t_lectures` (`tenant_code`, `lecture_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='講義の属性';

CREATE TABLE `t_lecture_instructors` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `lecture_code` varchar(30) NOT NULL COMMENT '講義コード',
  `user_id` varchar(30) NOT NULL COMMENT 'ユーザーID',
  PRIMARY KEY (`tenant_code`,`lecture_code`,`user_id`),
  KEY `idx_lecture_instructors_user` (`tenant_code`,`user_id`),
  CONSTRAINT `fk_lecture_instructors_lectures` FOREIGN KEY (`tenant_code`, `lecture_code`) REFERENCES `t_lectures` (`tenant_code`, `lecture_code`),
  CONSTRAINT `fk_lecture_instructors_users` FOREIGN KEY (`tenant_code`, `user_id`) REFERENCES `t_users` (`tenant_code`, `user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='講義担当';

CREATE TABLE `t_lecture_periods` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `lecture_code` varchar(30) NOT NULL COMMENT '講義コード',
  `lecture_date` date NOT NULL COMMENT '実施日',
  `period_no` tinyint unsigned NOT NULL COMMENT '時限',
  PRIMARY KEY (`tenant_code`,`lecture_code`,`lecture_date`,`period_no`),
  CONSTRAINT `fk_lecture_periods_lectures` FOREIGN KEY (`tenant_code`, `lecture_code`) REFERENCES `t_lectures` (`tenant_code`, `lecture_code`),
  CONSTRAINT `chk_lecture_periods_no` CHECK (`period_no` >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='開講時限';

-- ---------------------------------------------------------------------
-- 履修・出席
-- ---------------------------------------------------------------------

CREATE TABLE `t_enrollments` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `student_code` varchar(30) NOT NULL COMMENT '学籍番号',
  `lecture_code` varchar(30) NOT NULL COMMENT '講義コード',
  `fiscal_year` smallint unsigned NOT NULL COMMENT '年度（年度を管理しないテナントは 0）',
  `enrolled_on` date DEFAULT NULL COMMENT '履修登録日',
  PRIMARY KEY (`tenant_code`,`student_code`,`lecture_code`),
  KEY `idx_enrollments_student_year` (`tenant_code`,`student_code`,`fiscal_year`),
  KEY `idx_enrollments_lecture_year` (`tenant_code`,`lecture_code`,`fiscal_year`),
  CONSTRAINT `fk_enrollments_lecture_attributes` FOREIGN KEY (`tenant_code`, `lecture_code`, `fiscal_year`) REFERENCES `t_lecture_attributes` (`tenant_code`, `lecture_code`, `fiscal_year`),
  CONSTRAINT `fk_enrollments_student_attributes` FOREIGN KEY (`tenant_code`, `student_code`, `fiscal_year`) REFERENCES `t_student_attributes` (`tenant_code`, `student_code`, `fiscal_year`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='履修';

CREATE TABLE `t_attendance_statuses` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `status_code` char(3) NOT NULL COMMENT '出席区分コード',
  `status_name` varchar(20) NOT NULL COMMENT '出席区分名',
  `counts_as_required` boolean NOT NULL COMMENT '出席すべき時限に数える',
  `counts_as_attended` boolean NOT NULL COMMENT '出席として数える',
  `counts_as_absent` boolean NOT NULL DEFAULT 0 COMMENT '欠席として数える',
  `counts_as_late` boolean NOT NULL DEFAULT 0 COMMENT '遅刻として数える',
  `counts_as_early` boolean NOT NULL DEFAULT 0 COMMENT '早退として数える',
  `counts_as_unrecorded` boolean NOT NULL DEFAULT 0 COMMENT '未入力として扱う',
  `display_color` char(7) DEFAULT NULL COMMENT '表示色（#RRGGBB。NULL は色なし）',
  `display_order` tinyint unsigned NOT NULL COMMENT '表示順',
  PRIMARY KEY (`tenant_code`,`status_code`),
  CONSTRAINT `fk_attendance_statuses_tenants` FOREIGN KEY (`tenant_code`) REFERENCES `t_tenants` (`tenant_code`),
  CONSTRAINT `chk_attendance_statuses_color` CHECK (`display_color` IS NULL OR `display_color` REGEXP '^#[0-9A-Fa-f]{6}$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='出席区分';

CREATE TABLE `t_attendances` (
  `tenant_code` varchar(30) NOT NULL COMMENT 'テナントコード',
  `lecture_code` varchar(30) NOT NULL COMMENT '講義コード',
  `lecture_date` date NOT NULL COMMENT '実施日',
  `period_no` tinyint unsigned NOT NULL COMMENT '時限',
  `student_code` varchar(30) NOT NULL COMMENT '学籍番号',
  `status_code` char(3) NOT NULL COMMENT '出席区分コード',
  `recorded_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '記録日時',
  PRIMARY KEY (`tenant_code`,`lecture_code`,`lecture_date`,`period_no`,`student_code`),
  KEY `idx_attendances_status` (`tenant_code`,`status_code`),
  KEY `idx_attendances_student_status` (`tenant_code`,`student_code`,`lecture_code`,`status_code`),
  CONSTRAINT `fk_attendances_enrollments` FOREIGN KEY (`tenant_code`, `student_code`, `lecture_code`) REFERENCES `t_enrollments` (`tenant_code`, `student_code`, `lecture_code`),
  CONSTRAINT `fk_attendances_lecture_periods` FOREIGN KEY (`tenant_code`, `lecture_code`, `lecture_date`, `period_no`) REFERENCES `t_lecture_periods` (`tenant_code`, `lecture_code`, `lecture_date`, `period_no`),
  CONSTRAINT `fk_attendances_statuses` FOREIGN KEY (`tenant_code`, `status_code`) REFERENCES `t_attendance_statuses` (`tenant_code`, `status_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='出席';

-- ---------------------------------------------------------------------
-- アクセスログ（2026-12-16。だれが・いつ・どの画面を見たか・変えたか。IP アドレスとブラウザーの情報は記録しない）
-- ---------------------------------------------------------------------

CREATE TABLE `t_access_logs` (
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

-- ---------------------------------------------------------------------
-- Spring Session（JDBC）
-- ---------------------------------------------------------------------

CREATE TABLE `SPRING_SESSION` (
  `PRIMARY_ID` char(36) NOT NULL,
  `SESSION_ID` char(36) NOT NULL,
  `CREATION_TIME` bigint NOT NULL,
  `LAST_ACCESS_TIME` bigint NOT NULL,
  `MAX_INACTIVE_INTERVAL` int NOT NULL,
  `EXPIRY_TIME` bigint NOT NULL,
  `PRINCIPAL_NAME` varchar(100) DEFAULT NULL,
  PRIMARY KEY (`PRIMARY_ID`),
  UNIQUE KEY `SPRING_SESSION_IX1` (`SESSION_ID`),
  KEY `SPRING_SESSION_IX2` (`EXPIRY_TIME`),
  KEY `SPRING_SESSION_IX3` (`PRINCIPAL_NAME`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci ROW_FORMAT=DYNAMIC;

CREATE TABLE `SPRING_SESSION_ATTRIBUTES` (
  `SESSION_PRIMARY_ID` char(36) NOT NULL,
  `ATTRIBUTE_NAME` varchar(200) NOT NULL,
  `ATTRIBUTE_BYTES` blob NOT NULL,
  PRIMARY KEY (`SESSION_PRIMARY_ID`,`ATTRIBUTE_NAME`),
  CONSTRAINT `SPRING_SESSION_ATTRIBUTES_FK` FOREIGN KEY (`SESSION_PRIMARY_ID`) REFERENCES `SPRING_SESSION` (`PRIMARY_ID`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci ROW_FORMAT=DYNAMIC;
