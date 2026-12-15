-- テナント分離のテスト（TenantIsolationIntegrationTest）だけで、integration-data.sql のあとに入れるデータ
--   テナント TWIN は、NEEC とまったく同じコード（ユーザー ID・立場・出席区分・選択肢・木・講義・学籍番号・実施日・時限）を持つ。
--   名前はすべて「ツイン」で始め、NEEC の名前（プログラミング・山田・蒲田など）は使わない。
--   コードが同じなので、SQL の JOIN やサブクエリーにテナントの条件がなければ、別のテナントの行が混ざって見つかる。
--   件数も NEEC とわざと変えてある（履修者 3 名、時限 3 つ）。
--   消すのは integration-data.sql の DELETE（テストのたびに入れ直す）

INSERT INTO t_tenants (tenant_code, tenant_name, student_code_lengths, lecture_code_lengths) VALUES
  ('TWIN', 'ツイン学園', '9', '1, 2;3 4、5・6/7|8,9，10');

INSERT INTO t_tenant_idps
  (tenant_code, idp_code, idp_type, idp_name, display_order, issuer_uri, client_id, client_secret_name,
   scopes, subject_claim, match_type, match_claim, settings) VALUES
  ('TWIN', 'GOOGLE', 'GOOGLE', 'ツインのGoogle', 1, 'https://accounts.google.com', 'twin-client', NULL,
   'openid email profile', 'sub', 'CLAIM', 'email', NULL);

INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, manages_instructors,
                          assignable_as_instructor, display_order) VALUES
  ('TWIN', 'ADMIN', 'ツインの管理者', 1, TRUE, TRUE, 1),
  ('TWIN', 'STAFF', 'ツインの職員', 2, TRUE, TRUE, 2),
  ('TWIN', 'MANAGER', 'ツインの主任', 3, TRUE, TRUE, 3),
  ('TWIN', 'TEACHER', 'ツインの教員', 5, FALSE, TRUE, 4);

INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name, email) VALUES
  ('TWIN', 'adm', 'ADMIN', 'ツイン', '管理者', 'adm@twin.example.jp'),
  ('TWIN', 'stf', 'STAFF', 'ツイン', '職員', 'stf@twin.example.jp'),
  ('TWIN', 'tch', 'TEACHER', 'ツイン', '教員甲', 'tch@twin.example.jp'),
  ('TWIN', 'tch2', 'TEACHER', 'ツイン', '教員乙', 'tch2@twin.example.jp'),
  ('TWIN', 'mgr', 'MANAGER', 'ツイン', '主任', 'mgr@twin.example.jp');

INSERT INTO t_user_identities (tenant_code, user_id, idp_code, match_value) VALUES
  ('TWIN', 'adm', 'GOOGLE', 'adm@twin.example.jp');

INSERT INTO t_attendance_statuses
  (tenant_code, status_code, status_name, counts_as_attended, counts_as_required, display_order) VALUES
  ('TWIN', '000', 'ツイン未', FALSE, FALSE, 0),
  ('TWIN', '001', 'ツイン出', TRUE, TRUE, 1),
  ('TWIN', '002', 'ツイン欠', FALSE, TRUE, 2);

INSERT INTO t_attribute_definitions (tenant_code, target_type, attr_no, attr_name, value_set_no, display_order) VALUES
  ('TWIN', 'LECTURE', 3, 'ツイン校', 3, 1),
  ('TWIN', 'LECTURE', 4, 'ツイン科', 4, 2),
  ('TWIN', 'STUDENT', 1, 'ツイン校', 3, 1),
  ('TWIN', 'STUDENT', 2, 'ツイン科', 4, 2);

INSERT INTO t_attribute_values (tenant_code, value_code, value_set_no, value_name, display_order) VALUES
  ('TWIN', 'K', 3, 'ツイン本校', 1),
  ('TWIN', 'H', 3, 'ツイン分校', 2),
  ('TWIN', 'D1', 4, 'ツイン一科', 1),
  ('TWIN', 'D2', 4, 'ツイン二科', 2),
  ('TWIN', 'D3', 4, 'ツイン三科', 3);

INSERT INTO t_attribute_nodes (tenant_code, node_code, parent_node_code, value_code, display_order) VALUES
  ('TWIN', 'K', NULL, 'K', 1),
  ('TWIN', 'H', NULL, 'H', 2),
  ('TWIN', 'K-D1', 'K', 'D1', 1),
  ('TWIN', 'H-D2', 'H', 'D2', 1);

INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name) VALUES
  ('TWIN', 'L000000001', 'ツイン講義甲'),
  ('TWIN', 'L000000002', 'ツイン講義乙');

INSERT INTO t_lecture_attributes (tenant_code, lecture_code, fiscal_year, attr_03, attr_04) VALUES
  ('TWIN', 'L000000001', 2026, 'K', 'D1'),
  ('TWIN', 'L000000002', 2026, 'K', 'D1');

INSERT INTO t_lecture_instructors (tenant_code, lecture_code, user_id) VALUES
  ('TWIN', 'L000000001', 'tch'),
  ('TWIN', 'L000000002', 'tch');

INSERT INTO t_students (tenant_code, student_code, family_name, given_name) VALUES
  ('TWIN', 'S00000001', 'ツイン', '学生甲'),
  ('TWIN', 'S00000002', 'ツイン', '学生乙'),
  ('TWIN', 'S00000003', 'ツイン', '学生丙');

INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02) VALUES
  ('TWIN', 'S00000001', 2026, 'K', 'D1'),
  ('TWIN', 'S00000002', 2026, 'K', 'D1'),
  ('TWIN', 'S00000003', 2026, 'K', 'D1');

INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on) VALUES
  ('TWIN', 'S00000001', 'L000000001', 2026, '2026-10-01'),
  ('TWIN', 'S00000002', 'L000000001', 2026, '2026-10-01'),
  ('TWIN', 'S00000003', 'L000000001', 2026, '2026-10-01'),
  ('TWIN', 'S00000003', 'L000000002', 2026, '2026-10-01');

INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES
  ('TWIN', 'L000000001', '2026-10-05', 1),
  ('TWIN', 'L000000001', '2026-10-06', 2),
  ('TWIN', 'L000000001', '2026-10-07', 3),
  ('TWIN', 'L000000002', '2026-10-05', 1);

INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code, recorded_at) VALUES
  ('TWIN', 'L000000001', '2026-10-05', 1, 'S00000001', '002', '2026-10-05 10:00:00'),
  ('TWIN', 'L000000001', '2026-10-05', 1, 'S00000002', '002', '2026-10-05 10:00:00'),
  ('TWIN', 'L000000001', '2026-10-05', 1, 'S00000003', '001', '2026-10-05 10:00:00'),
  ('TWIN', 'L000000001', '2026-10-06', 2, 'S00000001', '002', '2026-10-06 10:00:00'),
  ('TWIN', 'L000000001', '2026-10-07', 3, 'S00000003', '001', '2026-10-07 10:00:00'),
  ('TWIN', 'L000000002', '2026-10-05', 1, 'S00000003', '002', '2026-10-05 10:00:00');
