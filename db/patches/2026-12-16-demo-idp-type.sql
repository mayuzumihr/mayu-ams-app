-- 作成済みの DB に、方式 DEMO（デモ用のログイン）を足す。db/schema-mysql84.sql の 2026-12-16 の変更と同じ内容。
-- 何度流してもよい（入れ済みでも同じ結果になる）。infra/db-vm/06_demo_reset.sh が VM で流す
ALTER TABLE t_tenant_idp_types
  DROP CHECK chk_tenant_idp_types_protocol,
  ADD CONSTRAINT chk_tenant_idp_types_protocol CHECK (protocol IN ('OIDC','SAML','DEMO'));
ALTER TABLE t_tenant_idp_types MODIFY protocol varchar(10) NOT NULL COMMENT '方式（OIDC / SAML / DEMO）';
INSERT IGNORE INTO t_tenant_idp_types (idp_type, idp_type_name, protocol, icon_name)
  VALUES ('DEMO', 'デモ（ID サービスなし）', 'DEMO', NULL);
