package net.mayuzumi.ams.tenant;

import java.util.Objects;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * DB への唯一の入口。
 *
 * <p>リポジトリは {@link JdbcClient} を直接使わず、必ずこれを通す（{@link JdbcClient} を直接使えるのは tenant パッケージだけ）。
 * SQL に {@code :tenant} がなければ実行せずにエラーにし、{@code :tenant} には今のテナントのコードを入れる。
 * これで、テナントの条件を書き忘れた SQL は動かない。
 *
 * <p>{@code :tenant} があることだけでは、すべての表が絞られているかは分からない。それは結合テストで、
 * 実行する SQL を解析して確かめている（{@code TenantSqlChecker}）。
 */
@Component
public class TenantJdbc {

    // :tenant の後ろに英数字や _ が続くもの（:tenants など）は、別の名前とみなす
    private static final Pattern TENANT_PARAM = Pattern.compile(":tenant(?![A-Za-z0-9_])");

    private final JdbcClient jdbc;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param jdbc DB につなぐ {@link JdbcClient}
     */
    TenantJdbc(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * テナントで絞る SQL を用意する。
     *
     * <p>返した {@link JdbcClient.StatementSpec} に、ほかのパラメーターを足して実行する。
     *
     * @param tenant ログインしている人のテナント
     * @param sql    実行する SQL（{@code :tenant} を必ず含む）
     * @return {@code :tenant} にテナントコードを入れた SQL
     * @throws NullPointerException     {@code tenant} が {@code null} のとき
     * @throws IllegalArgumentException SQL に {@code :tenant} がないとき（実行しない）
     */
    public JdbcClient.StatementSpec sql(TenantContext tenant, String sql) {
        Objects.requireNonNull(tenant, "tenant");
        if (!TENANT_PARAM.matcher(sql).find()) {
            throw new IllegalArgumentException("SQL に :tenant がありません: "
                    + sql.strip().lines().findFirst().orElse(""));
        }
        return jdbc.sql(sql).param("tenant", tenant.tenantCode());
    }
}
