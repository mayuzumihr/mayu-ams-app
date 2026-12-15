package net.mayuzumi.ams.home;

import java.util.Optional;

import org.springframework.stereotype.Repository;

import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;

/**
 * トップ画面に出す、テナント名（{@code t_tenants}）と ID サービスの名前（{@code t_tenant_idps}）を読む。
 */
@Repository
class TenantNameRepository {

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    TenantNameRepository(TenantJdbc db) {
        this.db = db;
    }

    /**
     * テナント名を読む。
     *
     * @param tenant ログインしている人のテナント
     * @return テナント名（{@code t_tenants.tenant_name}）
     */
    String findName(TenantContext tenant) {
        return db.sql(tenant, "SELECT tenant_name FROM t_tenants WHERE tenant_code = :tenant")
                .query(String.class)
                .single();
    }

    /**
     * ID サービスの名前を読む。
     *
     * @param tenant  ログインしている人のテナント
     * @param idpCode ID サービスのコード
     * @return ID サービスの名前（{@code t_tenant_idps.idp_name}）。開発用の LOCAL のように、表にない ID サービスは空
     */
    Optional<String> findIdpName(TenantContext tenant, String idpCode) {
        return db.sql(tenant, """
                SELECT idp_name FROM t_tenant_idps
                 WHERE tenant_code = :tenant AND idp_code = :idpCode
                """)
                .param("idpCode", idpCode)
                .query(String.class)
                .optional();
    }
}
