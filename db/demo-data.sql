-- =====================================================================
-- デモ用のテナント DEMO（ポートフォリオとして公開するデモ）の初期データ。すべて架空のデータ
--
-- 何度流してもよい：DEMO テナントのデータだけを消して入れ直す（ほかのテナントには触れない）。
-- DB の VM で毎晩流して、デモを試した人の変更を元に戻す（infra/db-vm/06_demo_reset.sh）。
-- 日付は流した日から決める（講義は今週を中心に過去 8 週・先 3 週、年度は今の年度）。同じ日に何度流しても同じ内容になる。
--
-- ログイン画面 /login/DEMO に、権限レベルごとのボタン（方式が DEMO の ID サービス）を 6 つ並べる。
--   ボタンの種類・表示名は t_tenant_idps、各ボタンの権限レベルは t_user_roles.permission_level で変えられる
--   （ここを直して流し直すか、DB を直接直す。直接直した分は次のリセットで元に戻る）
-- 流し方：mysql --default-character-set=utf8mb4 mayu_ams_app < db/demo-data.sql
-- =====================================================================

SET NAMES utf8mb4;

-- 今の年度（4 月から翌年 3 月）
SET @fy = YEAR(CURDATE() - INTERVAL 3 MONTH);
-- 今週の月曜日
SET @monday = CURDATE() - INTERVAL WEEKDAY(CURDATE()) DAY;

START TRANSACTION;

-- ---------------------------------------------------------------------
-- 消す（外部キーの参照元から順に。DEMO テナントだけ）
-- ---------------------------------------------------------------------
DELETE FROM t_attendances WHERE tenant_code = 'DEMO';
DELETE FROM t_lecture_periods WHERE tenant_code = 'DEMO';
DELETE FROM t_enrollments WHERE tenant_code = 'DEMO';
DELETE FROM t_lecture_instructors WHERE tenant_code = 'DEMO';
DELETE FROM t_lecture_attributes WHERE tenant_code = 'DEMO';
DELETE FROM t_lectures WHERE tenant_code = 'DEMO';
DELETE FROM t_student_attributes WHERE tenant_code = 'DEMO';
DELETE FROM t_students WHERE tenant_code = 'DEMO';
DELETE FROM t_attribute_nodes WHERE tenant_code = 'DEMO' ORDER BY LENGTH(node_code) DESC;
DELETE FROM t_attribute_definitions WHERE tenant_code = 'DEMO';
DELETE FROM t_attribute_values WHERE tenant_code = 'DEMO';
DELETE FROM t_attendance_statuses WHERE tenant_code = 'DEMO';
DELETE FROM t_user_identities WHERE tenant_code = 'DEMO';
DELETE FROM t_users WHERE tenant_code = 'DEMO';
DELETE FROM t_user_roles WHERE tenant_code = 'DEMO';
DELETE FROM t_tenant_idps WHERE tenant_code = 'DEMO';
-- デモのログインのセッションも消す（リセットの前の画面から続けさせない。PRINCIPAL_NAME は「テナントコード/ユーザー ID」）
DELETE FROM SPRING_SESSION WHERE PRINCIPAL_NAME LIKE 'DEMO/%';

-- ---------------------------------------------------------------------
-- テナント（ほかの表から参照されるので、消さずに上書きする）
-- 学籍番号は 8 文字、講義の時限は 1〜6
-- ---------------------------------------------------------------------
INSERT INTO t_tenants (tenant_code, tenant_name, student_code_lengths, lecture_code_lengths, lecture_period_max_value,
                       unrecorded_status_code, logo_dir_name, logo_file_name)
VALUES ('DEMO', 'デモ情報専門学校（架空）', '8', 'ALL', 6, '000', NULL, NULL)
ON DUPLICATE KEY UPDATE tenant_name = VALUES(tenant_name), student_code_lengths = VALUES(student_code_lengths),
  lecture_code_lengths = VALUES(lecture_code_lengths), lecture_period_max_value = VALUES(lecture_period_max_value),
  unrecorded_status_code = VALUES(unrecorded_status_code), logo_dir_name = NULL, logo_file_name = NULL;

-- ---------------------------------------------------------------------
-- 役割：権限レベル 1〜6 に 1 つずつ
-- ---------------------------------------------------------------------
INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, manages_instructors,
                          assignable_as_instructor, display_order) VALUES
  ('DEMO', 'ADMIN',    'システム管理者', 1, TRUE,  FALSE, 1),
  ('DEMO', 'STAFF',    '教務課職員',     2, TRUE,  FALSE, 2),
  ('DEMO', 'CHIEF',    '学科長',         3, TRUE,  TRUE,  3),
  ('DEMO', 'HOMEROOM', '担任教員',       4, FALSE, TRUE,  4),
  ('DEMO', 'TEACHER',  '一般教員',       5, FALSE, TRUE,  5),
  ('DEMO', 'PARTTIME', '非常勤講師',     6, FALSE, TRUE,  6);

-- ---------------------------------------------------------------------
-- ユーザー：demo. で始まる 6 人はデモのボタンでログインする人。t. で始まる 2 人は講義を持つだけの人
-- メールアドレスは例示用のドメイン（example.com）
-- ---------------------------------------------------------------------
INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name, family_name_kana, given_name_kana,
                     short_name, email) VALUES
  ('DEMO', 'demo.admin',    'ADMIN',    '青木', '翔',   'アオキ', 'ショウ',   NULL, 'demo.admin@example.com'),
  ('DEMO', 'demo.staff',    'STAFF',    '石川', '美咲', 'イシカワ', 'ミサキ', NULL, 'demo.staff@example.com'),
  ('DEMO', 'demo.chief',    'CHIEF',    '上田', '健一', 'ウエダ', 'ケンイチ', NULL, 'demo.chief@example.com'),
  ('DEMO', 'demo.homeroom', 'HOMEROOM', '遠藤', '由美', 'エンドウ', 'ユミ',   NULL, 'demo.homeroom@example.com'),
  ('DEMO', 'demo.teacher',  'TEACHER',  '大野', '拓也', 'オオノ', 'タクヤ',   NULL, 'demo.teacher@example.com'),
  ('DEMO', 'demo.parttime', 'PARTTIME', '加藤', '真理', 'カトウ', 'マリ',     NULL, 'demo.parttime@example.com'),
  ('DEMO', 't.kimura',      'TEACHER',  '木村', '誠',   'キムラ', 'マコト',   NULL, 't.kimura@example.com'),
  ('DEMO', 't.kondo',       'TEACHER',  '近藤', '彩',   'コンドウ', 'アヤ',   NULL, 't.kondo@example.com');

-- ---------------------------------------------------------------------
-- デモのボタン（方式が DEMO の ID サービス）と、ボタンでログインするユーザーの結び付き
-- issuer_uri と client_id は使わない（NOT NULL なので決まった値を入れる）
-- ---------------------------------------------------------------------
INSERT INTO t_tenant_idps (tenant_code, idp_code, idp_type, idp_name, display_order, issuer_uri, client_id,
                           subject_claim, match_type) VALUES
  ('DEMO', 'DEMO_ADMIN',    'DEMO', 'システム管理者として試す（レベル 1：すべての操作）',     1, 'urn:mayu-ams:demo', 'demo', 'sub', 'SUBJECT'),
  ('DEMO', 'DEMO_STAFF',    'DEMO', '教務課職員として試す（レベル 2：講義・学生の登録）',     2, 'urn:mayu-ams:demo', 'demo', 'sub', 'SUBJECT'),
  ('DEMO', 'DEMO_CHIEF',    'DEMO', '学科長として試す（レベル 3：すべての講義の出席を入力）', 3, 'urn:mayu-ams:demo', 'demo', 'sub', 'SUBJECT'),
  ('DEMO', 'DEMO_HOMEROOM', 'DEMO', '担任教員として試す（レベル 4：担当以外の講義も参照）',   4, 'urn:mayu-ams:demo', 'demo', 'sub', 'SUBJECT'),
  ('DEMO', 'DEMO_TEACHER',  'DEMO', '一般教員として試す（レベル 5：担当の講義だけ）',         5, 'urn:mayu-ams:demo', 'demo', 'sub', 'SUBJECT'),
  ('DEMO', 'DEMO_PARTTIME', 'DEMO', '非常勤講師として試す（レベル 6：担当の講義を参照のみ）', 6, 'urn:mayu-ams:demo', 'demo', 'sub', 'SUBJECT');

INSERT INTO t_user_identities (tenant_code, user_id, idp_code, idp_subject, linked_at) VALUES
  ('DEMO', 'demo.admin',    'DEMO_ADMIN',    'demo', CURDATE()),
  ('DEMO', 'demo.staff',    'DEMO_STAFF',    'demo', CURDATE()),
  ('DEMO', 'demo.chief',    'DEMO_CHIEF',    'demo', CURDATE()),
  ('DEMO', 'demo.homeroom', 'DEMO_HOMEROOM', 'demo', CURDATE()),
  ('DEMO', 'demo.teacher',  'DEMO_TEACHER',  'demo', CURDATE()),
  ('DEMO', 'demo.parttime', 'DEMO_PARTTIME', 'demo', CURDATE());

-- ---------------------------------------------------------------------
-- 出席区分（000 が未入力）
-- ---------------------------------------------------------------------
INSERT INTO t_attendance_statuses (tenant_code, status_code, status_name, counts_as_required, counts_as_attended,
                                   counts_as_absent, counts_as_late, counts_as_early, counts_as_unrecorded,
                                   display_color, display_order) VALUES
  ('DEMO', '000', '未入力', FALSE, FALSE, FALSE, FALSE, FALSE, TRUE,  NULL,      0),
  ('DEMO', '001', '出席',   TRUE,  TRUE,  FALSE, FALSE, FALSE, FALSE, '#2E7D32', 1),
  ('DEMO', '002', '遅刻',   TRUE,  TRUE,  FALSE, TRUE,  FALSE, FALSE, '#F9A825', 2),
  ('DEMO', '003', '早退',   TRUE,  TRUE,  FALSE, FALSE, TRUE,  FALSE, '#EF6C00', 3),
  ('DEMO', '004', '欠席',   TRUE,  FALSE, TRUE,  FALSE, FALSE, FALSE, '#C62828', 4),
  ('DEMO', '005', '公欠',   FALSE, FALSE, FALSE, FALSE, FALSE, FALSE, '#1565C0', 5);

-- ---------------------------------------------------------------------
-- 属性：学生も講義も「学科」（属性 1）と「学年」（属性 2）。木は 学科 → 学年
-- ---------------------------------------------------------------------
INSERT INTO t_attribute_values (tenant_code, value_code, value_set_no, value_name, display_order) VALUES
  ('DEMO', 'IT', 1, '情報処理科',     1),
  ('DEMO', 'WD', 1, 'Web デザイン科', 2),
  ('DEMO', 'BZ', 1, 'ビジネス科',     3),
  ('DEMO', 'Y1', 2, '1 年',           1),
  ('DEMO', 'Y2', 2, '2 年',           2);

INSERT INTO t_attribute_definitions (tenant_code, target_type, attr_no, attr_name, value_set_no, display_order) VALUES
  ('DEMO', 'STUDENT', 1, '学科', 1, 1),
  ('DEMO', 'STUDENT', 2, '学年', 2, 2),
  ('DEMO', 'LECTURE', 1, '学科', 1, 1),
  ('DEMO', 'LECTURE', 2, '学年', 2, 2);

INSERT INTO t_attribute_nodes (tenant_code, node_code, parent_node_code, value_code, display_order) VALUES
  ('DEMO', 'IT', NULL, 'IT', 1),
  ('DEMO', 'WD', NULL, 'WD', 2),
  ('DEMO', 'BZ', NULL, 'BZ', 3),
  ('DEMO', 'IT-Y1', 'IT', 'Y1', 1),
  ('DEMO', 'IT-Y2', 'IT', 'Y2', 2),
  ('DEMO', 'WD-Y1', 'WD', 'Y1', 1),
  ('DEMO', 'WD-Y2', 'WD', 'Y2', 2),
  ('DEMO', 'BZ-Y1', 'BZ', 'Y1', 1),
  ('DEMO', 'BZ-Y2', 'BZ', 'Y2', 2);

-- ---------------------------------------------------------------------
-- 学生：学科 3 × 学年 2 のクラスに 8 人ずつ（48 人）。学籍番号は D + 学科の番号 + 学年 + 連番 5 桁
-- ---------------------------------------------------------------------
INSERT INTO t_students (tenant_code, student_code, family_name, given_name, family_name_kana, given_name_kana) VALUES
  ('DEMO', 'D1100001', '佐藤', '結衣', 'サトウ', 'ユイ'),
  ('DEMO', 'D1100002', '中村', '大和', 'ナカムラ', 'ヤマト'),
  ('DEMO', 'D1100003', '松本', '芽依', 'マツモト', 'メイ'),
  ('DEMO', 'D1100004', '池田', '陽翔', 'イケダ', 'ハルト'),
  ('DEMO', 'D1100005', '伊藤', '葵', 'イトウ', 'アオイ'),
  ('DEMO', 'D1100006', '山田', '颯太', 'ヤマダ', 'ソウタ'),
  ('DEMO', 'D1100007', '斎藤', '莉子', 'サイトウ', 'リコ'),
  ('DEMO', 'D1100008', '鈴木', '湊', 'スズキ', 'ミナト'),
  ('DEMO', 'D1200001', '小林', '凛', 'コバヤシ', 'リン'),
  ('DEMO', 'D1200002', '井上', '海斗', 'イノウエ', 'カイト'),
  ('DEMO', 'D1200003', '橋本', '美咲', 'ハシモト', 'ミサキ'),
  ('DEMO', 'D1200004', '渡辺', '悠真', 'ワタナベ', 'ユウマ'),
  ('DEMO', 'D1200005', '佐々木', '紗希', 'ササキ', 'サキ'),
  ('DEMO', 'D1200006', '清水', '蓮', 'シミズ', 'レン'),
  ('DEMO', 'D1200007', '高橋', '陽菜', 'タカハシ', 'ヒナ'),
  ('DEMO', 'D1200008', '加藤', '樹', 'カトウ', 'イツキ'),
  ('DEMO', 'D2100001', '木下', '蓮', 'キノシタ', 'レン'),
  ('DEMO', 'D2100002', '阿部', '陽菜', 'アベ', 'ヒナ'),
  ('DEMO', 'D2100003', '山本', '樹', 'ヤマモト', 'イツキ'),
  ('DEMO', 'D2100004', '山口', '結衣', 'ヤマグチ', 'ユイ'),
  ('DEMO', 'D2100005', '森', '大和', 'モリ', 'ヤマト'),
  ('DEMO', 'D2100006', '田中', '芽依', 'タナカ', 'メイ'),
  ('DEMO', 'D2100007', '吉田', '陽翔', 'ヨシダ', 'ハルト'),
  ('DEMO', 'D2100008', '林', '葵', 'ハヤシ', 'アオイ'),
  ('DEMO', 'D2200001', '佐藤', '颯太', 'サトウ', 'ソウタ'),
  ('DEMO', 'D2200002', '中村', '莉子', 'ナカムラ', 'リコ'),
  ('DEMO', 'D2200003', '松本', '湊', 'マツモト', 'ミナト'),
  ('DEMO', 'D2200004', '池田', '凛', 'イケダ', 'リン'),
  ('DEMO', 'D2200005', '伊藤', '海斗', 'イトウ', 'カイト'),
  ('DEMO', 'D2200006', '山田', '美咲', 'ヤマダ', 'ミサキ'),
  ('DEMO', 'D2200007', '斎藤', '悠真', 'サイトウ', 'ユウマ'),
  ('DEMO', 'D2200008', '鈴木', '紗希', 'スズキ', 'サキ'),
  ('DEMO', 'D3100001', '小林', '美咲', 'コバヤシ', 'ミサキ'),
  ('DEMO', 'D3100002', '井上', '悠真', 'イノウエ', 'ユウマ'),
  ('DEMO', 'D3100003', '橋本', '紗希', 'ハシモト', 'サキ'),
  ('DEMO', 'D3100004', '渡辺', '蓮', 'ワタナベ', 'レン'),
  ('DEMO', 'D3100005', '佐々木', '陽菜', 'ササキ', 'ヒナ'),
  ('DEMO', 'D3100006', '清水', '樹', 'シミズ', 'イツキ'),
  ('DEMO', 'D3100007', '高橋', '結衣', 'タカハシ', 'ユイ'),
  ('DEMO', 'D3100008', '加藤', '大和', 'カトウ', 'ヤマト'),
  ('DEMO', 'D3200001', '木下', '芽依', 'キノシタ', 'メイ'),
  ('DEMO', 'D3200002', '阿部', '陽翔', 'アベ', 'ハルト'),
  ('DEMO', 'D3200003', '山本', '葵', 'ヤマモト', 'アオイ'),
  ('DEMO', 'D3200004', '山口', '颯太', 'ヤマグチ', 'ソウタ'),
  ('DEMO', 'D3200005', '森', '莉子', 'モリ', 'リコ'),
  ('DEMO', 'D3200006', '田中', '湊', 'タナカ', 'ミナト'),
  ('DEMO', 'D3200007', '吉田', '凛', 'ヨシダ', 'リン'),
  ('DEMO', 'D3200008', '林', '海斗', 'ハヤシ', 'カイト');

INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02) VALUES
  ('DEMO', 'D1100001', @fy, 'IT', 'Y1'),
  ('DEMO', 'D1100002', @fy, 'IT', 'Y1'),
  ('DEMO', 'D1100003', @fy, 'IT', 'Y1'),
  ('DEMO', 'D1100004', @fy, 'IT', 'Y1'),
  ('DEMO', 'D1100005', @fy, 'IT', 'Y1'),
  ('DEMO', 'D1100006', @fy, 'IT', 'Y1'),
  ('DEMO', 'D1100007', @fy, 'IT', 'Y1'),
  ('DEMO', 'D1100008', @fy, 'IT', 'Y1'),
  ('DEMO', 'D1200001', @fy, 'IT', 'Y2'),
  ('DEMO', 'D1200002', @fy, 'IT', 'Y2'),
  ('DEMO', 'D1200003', @fy, 'IT', 'Y2'),
  ('DEMO', 'D1200004', @fy, 'IT', 'Y2'),
  ('DEMO', 'D1200005', @fy, 'IT', 'Y2'),
  ('DEMO', 'D1200006', @fy, 'IT', 'Y2'),
  ('DEMO', 'D1200007', @fy, 'IT', 'Y2'),
  ('DEMO', 'D1200008', @fy, 'IT', 'Y2'),
  ('DEMO', 'D2100001', @fy, 'WD', 'Y1'),
  ('DEMO', 'D2100002', @fy, 'WD', 'Y1'),
  ('DEMO', 'D2100003', @fy, 'WD', 'Y1'),
  ('DEMO', 'D2100004', @fy, 'WD', 'Y1'),
  ('DEMO', 'D2100005', @fy, 'WD', 'Y1'),
  ('DEMO', 'D2100006', @fy, 'WD', 'Y1'),
  ('DEMO', 'D2100007', @fy, 'WD', 'Y1'),
  ('DEMO', 'D2100008', @fy, 'WD', 'Y1'),
  ('DEMO', 'D2200001', @fy, 'WD', 'Y2'),
  ('DEMO', 'D2200002', @fy, 'WD', 'Y2'),
  ('DEMO', 'D2200003', @fy, 'WD', 'Y2'),
  ('DEMO', 'D2200004', @fy, 'WD', 'Y2'),
  ('DEMO', 'D2200005', @fy, 'WD', 'Y2'),
  ('DEMO', 'D2200006', @fy, 'WD', 'Y2'),
  ('DEMO', 'D2200007', @fy, 'WD', 'Y2'),
  ('DEMO', 'D2200008', @fy, 'WD', 'Y2'),
  ('DEMO', 'D3100001', @fy, 'BZ', 'Y1'),
  ('DEMO', 'D3100002', @fy, 'BZ', 'Y1'),
  ('DEMO', 'D3100003', @fy, 'BZ', 'Y1'),
  ('DEMO', 'D3100004', @fy, 'BZ', 'Y1'),
  ('DEMO', 'D3100005', @fy, 'BZ', 'Y1'),
  ('DEMO', 'D3100006', @fy, 'BZ', 'Y1'),
  ('DEMO', 'D3100007', @fy, 'BZ', 'Y1'),
  ('DEMO', 'D3100008', @fy, 'BZ', 'Y1'),
  ('DEMO', 'D3200001', @fy, 'BZ', 'Y2'),
  ('DEMO', 'D3200002', @fy, 'BZ', 'Y2'),
  ('DEMO', 'D3200003', @fy, 'BZ', 'Y2'),
  ('DEMO', 'D3200004', @fy, 'BZ', 'Y2'),
  ('DEMO', 'D3200005', @fy, 'BZ', 'Y2'),
  ('DEMO', 'D3200006', @fy, 'BZ', 'Y2'),
  ('DEMO', 'D3200007', @fy, 'BZ', 'Y2'),
  ('DEMO', 'D3200008', @fy, 'BZ', 'Y2');

-- ---------------------------------------------------------------------
-- 講義：クラスごとに 2 つ（12 講義）。講義コードは 学科 + 学年 + 連番
-- ---------------------------------------------------------------------
INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name, note) VALUES
  ('DEMO', 'IT101', 'プログラミング基礎',         'Java の基本文法から、簡単なアプリの作成まで。'),
  ('DEMO', 'IT102', 'コンピュータシステム',       NULL),
  ('DEMO', 'IT201', 'Web アプリケーション開発',   'Spring Boot を使ったチーム開発。'),
  ('DEMO', 'IT202', 'データベース設計',           NULL),
  ('DEMO', 'WD101', 'デザイン基礎',               NULL),
  ('DEMO', 'WD102', 'HTML/CSS 入門',              NULL),
  ('DEMO', 'WD201', 'UI/UX デザイン',             NULL),
  ('DEMO', 'WD202', 'ポートフォリオ制作',         '卒業制作の作品集をまとめる。'),
  ('DEMO', 'BZ101', '簿記入門',                   NULL),
  ('DEMO', 'BZ102', 'ビジネスマナー',             NULL),
  ('DEMO', 'BZ201', 'マーケティング',             NULL),
  ('DEMO', 'BZ202', '情報リテラシー',             NULL);

INSERT INTO t_lecture_attributes (tenant_code, lecture_code, fiscal_year, attr_01, attr_02) VALUES
  ('DEMO', 'IT101', @fy, 'IT', 'Y1'), ('DEMO', 'IT102', @fy, 'IT', 'Y1'),
  ('DEMO', 'IT201', @fy, 'IT', 'Y2'), ('DEMO', 'IT202', @fy, 'IT', 'Y2'),
  ('DEMO', 'WD101', @fy, 'WD', 'Y1'), ('DEMO', 'WD102', @fy, 'WD', 'Y1'),
  ('DEMO', 'WD201', @fy, 'WD', 'Y2'), ('DEMO', 'WD202', @fy, 'WD', 'Y2'),
  ('DEMO', 'BZ101', @fy, 'BZ', 'Y1'), ('DEMO', 'BZ102', @fy, 'BZ', 'Y1'),
  ('DEMO', 'BZ201', @fy, 'BZ', 'Y2'), ('DEMO', 'BZ202', @fy, 'BZ', 'Y2');

-- 講義担当：デモのボタンの人が、それぞれの権限レベルで操作できる講義を持つ
INSERT INTO t_lecture_instructors (tenant_code, lecture_code, user_id) VALUES
  ('DEMO', 'IT101', 'demo.teacher'),
  ('DEMO', 'IT102', 'demo.teacher'),
  ('DEMO', 'IT201', 'demo.homeroom'),
  ('DEMO', 'IT202', 'demo.homeroom'),
  ('DEMO', 'WD101', 't.kimura'),
  ('DEMO', 'WD102', 'demo.parttime'),
  ('DEMO', 'WD201', 't.kimura'),
  ('DEMO', 'WD202', 't.kimura'),
  ('DEMO', 'BZ101', 'demo.chief'),
  ('DEMO', 'BZ102', 't.kondo'),
  ('DEMO', 'BZ201', 't.kondo'),
  ('DEMO', 'BZ202', 't.kondo');

-- 履修：クラスの学生が、そのクラスの講義をすべて履修する（学科・学年が同じもの）
INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on)
SELECT s.tenant_code, s.student_code, l.lecture_code, @fy, MAKEDATE(@fy, 1) + INTERVAL 3 MONTH
  FROM t_student_attributes s
  JOIN t_lecture_attributes l ON l.tenant_code = s.tenant_code AND l.fiscal_year = s.fiscal_year
                             AND l.attr_01 = s.attr_01 AND l.attr_02 = s.attr_02
 WHERE s.tenant_code = 'DEMO' AND s.fiscal_year = @fy;

-- ---------------------------------------------------------------------
-- 開講時限：講義ごとに決まった曜日・時限で、毎週 1 回（今週を中心に過去 8 週・先 3 週）
-- ---------------------------------------------------------------------
INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)
WITH RECURSIVE weeks (w) AS (SELECT -8 UNION ALL SELECT w + 1 FROM weeks WHERE w < 3),
     schedule (lecture_code, weekday, period_no) AS (
       SELECT 'IT101', 0, 1 UNION ALL SELECT 'IT102', 2, 2 UNION ALL
       SELECT 'IT201', 0, 3 UNION ALL SELECT 'IT202', 3, 1 UNION ALL
       SELECT 'WD101', 1, 1 UNION ALL SELECT 'WD102', 3, 3 UNION ALL
       SELECT 'WD201', 1, 2 UNION ALL SELECT 'WD202', 4, 4 UNION ALL
       SELECT 'BZ101', 2, 1 UNION ALL SELECT 'BZ102', 4, 2 UNION ALL
       SELECT 'BZ201', 1, 4 UNION ALL SELECT 'BZ202', 2, 3)
SELECT 'DEMO', s.lecture_code, @monday + INTERVAL (weeks.w * 7 + s.weekday) DAY, s.period_no
  FROM schedule s CROSS JOIN weeks;

-- ---------------------------------------------------------------------
-- 出席：開講時限 × 履修者のすべてに 1 行（アプリと同じ。未入力は 000）
--   今日より前は、決まった乱数（CRC32）で出席・遅刻・早退・欠席・公欠を入れる。
--   各クラスの連番 7・8 の学生は欠席が多い（出席率リストで目立つように）。
--   一般教員（demo.teacher）の講義の直近 1 週間と、今日から先は未入力のまま（デモで入力を試せるように）
-- ---------------------------------------------------------------------
INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code, recorded_at)
SELECT x.tenant_code, x.lecture_code, x.lecture_date, x.period_no, x.student_code,
       CASE
         WHEN x.lecture_date >= CURDATE() THEN '000'
         WHEN x.lecture_code IN ('IT101', 'IT102') AND x.lecture_date >= CURDATE() - INTERVAL 7 DAY THEN '000'
         WHEN x.r < IF(x.weak, 55, 84) THEN '001'
         WHEN x.r < IF(x.weak, 62, 90) THEN '002'
         WHEN x.r < IF(x.weak, 66, 93) THEN '003'
         WHEN x.r < 98 THEN '004'
         ELSE '005'
       END,
       -- 記録日時：入力済みは講義の日の授業のあと（9 時 + 時限）、未入力は流した日の 0 時（2 回流しても同じ値になるように）
       IF(x.lecture_date >= CURDATE() OR (x.lecture_code IN ('IT101', 'IT102') AND x.lecture_date >= CURDATE() - INTERVAL 7 DAY),
          CAST(CURDATE() AS DATETIME), CAST(x.lecture_date AS DATETIME) + INTERVAL (9 + x.period_no) HOUR)
  FROM (SELECT p.tenant_code, p.lecture_code, p.lecture_date, p.period_no, e.student_code,
               MOD(CRC32(CONCAT(e.student_code, '/', p.lecture_code, '/', p.lecture_date)), 100) AS r,
               RIGHT(e.student_code, 1) IN ('7', '8') AS weak
          FROM t_lecture_periods p
          JOIN t_enrollments e ON e.tenant_code = p.tenant_code AND e.lecture_code = p.lecture_code
         WHERE p.tenant_code = 'DEMO') x;

COMMIT;
