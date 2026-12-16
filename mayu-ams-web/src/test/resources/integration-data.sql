-- 結合テストのデータ（IntegrationTestBase がテストのたびに入れ直す）
--   テナントは NEEC と OTHER の 2 つ。OTHER のデータが NEEC の画面から見えないことを確かめる
--   NEEC のユーザー：adm（システム管理者）、stf（事務職員）、tch（教員。L000000001 の担当）、tch2（教員。担当なし）

DELETE FROM t_attendances;
DELETE FROM t_lecture_periods;
DELETE FROM t_enrollments;
DELETE FROM t_lecture_instructors;
DELETE FROM t_user_identities;
DELETE FROM t_users;
DELETE FROM t_user_roles;
DELETE FROM t_student_attributes;
DELETE FROM t_lecture_attributes;
DELETE FROM t_students;
DELETE FROM t_lectures;
DELETE FROM t_attribute_nodes ORDER BY LENGTH(node_code) DESC;
DELETE FROM t_attribute_values;
DELETE FROM t_attribute_definitions;
DELETE FROM t_attendance_statuses;
DELETE FROM t_tenant_idps;
DELETE FROM t_access_logs;
DELETE FROM SPRING_SESSION_ATTRIBUTES;
DELETE FROM SPRING_SESSION;
DELETE FROM t_tenants;

-- 学籍番号のルール：NEEC は 9 文字だけ、講義コードは 1〜10 文字（区切りの揺れも入れてある）。OTHER は既定値（ALL。1〜30 文字）。ロゴは NEEC だけ
-- 未入力の出席区分：NEEC は既定値の 000。OTHER は 900（000 をプログラムに書いていないことを確かめるため）
INSERT INTO t_tenants (tenant_code, tenant_name, student_code_lengths, lecture_code_lengths, logo_dir_name, logo_file_name) VALUES
  ('NEEC', '日本工学院', '9', '1, 2;3 4、5・6/7|8,9，10', 'neec', 'neec-logo.png');
INSERT INTO t_tenants (tenant_code, tenant_name, unrecorded_status_code) VALUES
  ('OTHER', '別の学校', '900');

INSERT INTO t_tenant_idps
  (tenant_code, idp_code, idp_type, idp_name, display_order, issuer_uri, client_id, client_secret_name,
   scopes, subject_claim, match_type, match_claim, settings) VALUES
  ('NEEC', 'GOOGLE', 'GOOGLE', 'Google', 1, 'https://accounts.google.com', 'client', NULL,
   'openid email profile', 'sub', 'CLAIM', 'email', NULL),
  ('NEEC', 'GAKUNIN', 'SAML', '学認', 2, 'https://idp.example.jp/metadata', 'sp', NULL,
   NULL, 'sub', 'SUBJECT', NULL, NULL);

-- 立場：OTHER は名前を変え、事務職員も講義担当にできる（テナントごとに設定できることを確かめる）
-- 権限レベル：1 すべてのメニュー / 2 講義・学生の追加・変更・削除 / 3 すべての講義の出席 / 5 担当の講義の出席（4・6 は使うテストで足す）
-- 講義担当者を操作できる（manages_instructors）：レベル 1〜3 の立場（一般教員はできない）
INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, manages_instructors,
                          assignable_as_instructor, display_order) VALUES
  ('NEEC', 'ADMIN', 'システム管理者', 1, TRUE, FALSE, 1),
  ('NEEC', 'STAFF', '事務職員', 2, TRUE, FALSE, 2),
  ('NEEC', 'MANAGER', '管理職教員', 3, TRUE, TRUE, 3),
  ('NEEC', 'TEACHER', '一般教員', 5, FALSE, TRUE, 4),
  ('OTHER', 'ADMIN', '他校の管理者', 1, TRUE, FALSE, 1),
  ('OTHER', 'STAFF', '他校の職員', 2, TRUE, TRUE, 2);

INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name) VALUES
  ('NEEC', 'adm', 'ADMIN', '管理', '太郎'),
  ('NEEC', 'stf', 'STAFF', '事務', '花子'),
  ('NEEC', 'tch', 'TEACHER', '教員', '一郎'),
  ('NEEC', 'tch2', 'TEACHER', '教員', '二郎'),
  ('NEEC', 'mgr', 'MANAGER', '主任', '三郎'),
  ('OTHER', 'oadm', 'ADMIN', '他校', '管理');

INSERT INTO t_attendance_statuses
  (tenant_code, status_code, status_name, counts_as_attended, counts_as_required, display_order) VALUES
  ('NEEC', '000', '未入力', FALSE, FALSE, 0),
  ('NEEC', '001', '出席', TRUE, TRUE, 1),
  ('NEEC', '002', '欠席', FALSE, TRUE, 2),
  ('OTHER', '900', '未入力', FALSE, FALSE, 0),
  ('OTHER', '901', '他校の区分', TRUE, TRUE, 1);

-- 属性：講義は 3 学校・4 学科、学生は 1 学校・2 学科。選択肢はどちらも 3（学校）と 4（学科）
INSERT INTO t_attribute_definitions (tenant_code, target_type, attr_no, attr_name, value_set_no, display_order) VALUES
  ('NEEC', 'LECTURE', 3, '学校', 3, 1),
  ('NEEC', 'LECTURE', 4, '学科', 4, 2),
  ('NEEC', 'STUDENT', 1, '学校', 3, 1),
  ('NEEC', 'STUDENT', 2, '学科', 4, 2);

INSERT INTO t_attribute_values (tenant_code, value_code, value_set_no, value_name, display_order) VALUES
  ('NEEC', 'K', 3, '蒲田', 1),
  ('NEEC', 'H', 3, '北海道', 2),
  ('NEEC', 'D1', 4, '情報処理科', 1),
  ('NEEC', 'D2', 4, '機械科', 2),
  ('NEEC', 'D3', 4, '使っていない学科', 3),
  ('OTHER', 'OX', 3, '他校の学校', 1);

INSERT INTO t_attribute_nodes (tenant_code, node_code, parent_node_code, value_code, display_order) VALUES
  ('NEEC', 'K', NULL, 'K', 1),
  ('NEEC', 'H', NULL, 'H', 2),
  ('NEEC', 'K-D1', 'K', 'D1', 1),
  ('NEEC', 'H-D2', 'H', 'D2', 1);

INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name) VALUES
  ('NEEC', 'L000000001', 'プログラミング'),
  ('NEEC', 'L000000002', '数学'),
  ('OTHER', 'LX00000001', '他校の講義');

-- 講義の年度と属性（すべての講義に 1 行。L000000002 と他校の講義は、属性を選んでいない）
INSERT INTO t_lecture_attributes (tenant_code, lecture_code, fiscal_year, attr_03, attr_04) VALUES
  ('NEEC', 'L000000001', 2026, 'K', 'D1'),
  ('NEEC', 'L000000002', 2026, NULL, NULL),
  ('OTHER', 'LX00000001', 2026, NULL, NULL);

INSERT INTO t_lecture_instructors (tenant_code, lecture_code, user_id) VALUES
  ('NEEC', 'L000000001', 'tch');

INSERT INTO t_students (tenant_code, student_code, family_name, given_name, family_name_kana, given_name_kana) VALUES
  ('NEEC', 'S00000001', '山田', '太郎', 'やまだ', 'たろう'),
  ('NEEC', 'S00000002', '佐藤', '花子', 'さとう', 'はなこ'),
  ('NEEC', 'S00000003', '鈴木', '一郎', NULL, NULL),
  ('OTHER', 'SX0000001', '他校', '学生', 'たこう', 'がくせい');

-- 履修している学生の、その年度の属性の行（履修の外部キーの相手。属性は選んでいない。テストで属性を入れるときは、この行を書き換える）
INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year) VALUES
  ('NEEC', 'S00000001', 2026),
  ('NEEC', 'S00000002', 2026),
  ('OTHER', 'SX0000001', 2026);

INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on) VALUES
  ('NEEC', 'S00000001', 'L000000001', 2026, '2026-10-01'),
  ('NEEC', 'S00000002', 'L000000001', 2026, '2026-10-01'),
  ('OTHER', 'SX0000001', 'LX00000001', 2026, '2026-10-01');
