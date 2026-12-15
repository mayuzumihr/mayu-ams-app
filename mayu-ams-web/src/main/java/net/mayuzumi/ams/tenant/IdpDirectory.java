package net.mayuzumi.ams.tenant;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

/**
 * テナントの ID サービス（{@code t_tenant_idps} と種類の {@code t_tenant_idp_types}）を読む。
 *
 * <p>追加の設定（{@code settings} の JSON）のうち、Google Workspace のドメイン（hd）と、
 * 確認済みのメールアドレスだけを受け付けるか（require_email_verified）を読む。
 */
@Component
class IdpDirectory {

    private static final String SELECT = """
            SELECT i.idp_code, i.idp_type, t.protocol, t.icon_name, i.idp_name, i.display_order, i.issuer_uri, i.client_id,
                   i.client_secret_name, i.scopes, i.subject_claim, i.match_type, i.match_claim,
                   JSON_VALUE(i.settings, '$.hd') AS hosted_domain,
                   JSON_VALUE(i.settings, '$.require_email_verified') AS require_email_verified
              FROM t_tenant_idps i
              JOIN t_tenant_idp_types t ON t.idp_type = i.idp_type
             WHERE i.tenant_code = :tenant
            """;

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    IdpDirectory(TenantJdbc db) {
        this.db = db;
    }

    /**
     * テナントの ID サービスをすべて読む。
     *
     * @param tenant テナント
     * @return ID サービス（ログイン画面に並べる順。表示順、同じなら ID サービスのコードの順）
     */
    List<IdpConfig> findAll(TenantContext tenant) {
        return db.sql(tenant, SELECT + " ORDER BY i.display_order, i.idp_code")
                .query(IdpDirectory::map)
                .list();
    }

    /**
     * ID サービスのコードで探す。
     *
     * @param tenant  テナント
     * @param idpCode ID サービスのコード
     * @return ID サービス。テナントになければ空
     */
    Optional<IdpConfig> find(TenantContext tenant, String idpCode) {
        return db.sql(tenant, SELECT + " AND i.idp_code = :idpCode")
                .param("idpCode", idpCode)
                .query(IdpDirectory::map)
                .optional();
    }

    private static IdpConfig map(ResultSet rs, int rowNum) throws SQLException {
        String required = rs.getString("require_email_verified");
        return new IdpConfig(rs.getString("idp_code"), rs.getString("idp_type"), rs.getString("protocol"),
                rs.getString("idp_name"), rs.getInt("display_order"), rs.getString("issuer_uri"),
                rs.getString("client_id"), rs.getString("client_secret_name"), rs.getString("scopes"),
                rs.getString("subject_claim"), rs.getString("match_type"), rs.getString("match_claim"),
                rs.getString("hosted_domain"), "true".equalsIgnoreCase(required) || "1".equals(required),
                rs.getString("icon_name"));
    }
}
