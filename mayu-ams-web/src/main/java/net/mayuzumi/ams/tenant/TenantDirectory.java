package net.mayuzumi.ams.tenant;

import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * テナント（{@code t_tenants}）を探す。
 *
 * <p>ログインの前、テナントが決まる前に使うので、{@link TenantJdbc} を通さず、テナントの条件なしで読む唯一の場所。
 * {@code t_tenants} 以外は読まないこと。
 */
@Component
class TenantDirectory {

    /**
     * テナントのロゴのファイルの場所（{@code static/img/tenant/} の下）。
     *
     * @param logoDirName  サブディレクトリー名（{@code t_tenants.logo_dir_name}）
     * @param logoFileName ファイル名（{@code t_tenants.logo_file_name}）
     */
    record Logo(String logoDirName, String logoFileName) {
    }

    private final JdbcClient jdbc;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param jdbc DB につなぐ {@link JdbcClient}
     */
    TenantDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * テナントコードからテナントを探す（ログイン画面の URL や、ログインに使った接続の名前から）。
     *
     * @param tenantCode テナントコード（画面の URL などから受け取った値）
     * @return テナント。{@code t_tenants} になければ空
     */
    Optional<TenantContext> findByCode(String tenantCode) {
        return jdbc.sql("SELECT tenant_code FROM t_tenants WHERE tenant_code = :code")
                .param("code", tenantCode)
                .query(String.class)
                .optional()
                .map(TenantContext::new);
    }

    /**
     * テナント名を読む（ログイン画面の表示用）。
     *
     * @param tenant テナント
     * @return テナント名（{@code t_tenants.tenant_name}）
     */
    String findName(TenantContext tenant) {
        return jdbc.sql("SELECT tenant_name FROM t_tenants WHERE tenant_code = :code")
                .param("code", tenant.tenantCode())
                .query(String.class)
                .single();
    }

    /**
     * テナントのロゴの場所を読む（ログイン画面の表示用）。ファイルがあるかは確かめない。
     *
     * @param tenant テナント
     * @return ロゴの場所。サブディレクトリー名かファイル名がなければ空
     */
    Optional<Logo> findLogo(TenantContext tenant) {
        return jdbc.sql("""
                SELECT logo_dir_name, logo_file_name
                  FROM t_tenants
                 WHERE tenant_code = :code AND logo_dir_name IS NOT NULL AND logo_file_name IS NOT NULL
                """)
                .param("code", tenant.tenantCode())
                .query(Logo.class)
                .optional();
    }
}
