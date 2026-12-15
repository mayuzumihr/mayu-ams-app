package net.mayuzumi.ams.tenant;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

/**
 * テナントの立場（{@code t_user_roles}）を読む。
 *
 * <p>ユーザーの登録・変更の画面の選択肢と、CSV ファイルの立場コードのチェックに使う。
 * 立場の設定の画面は、自分のリポジトリ（{@code RoleSettingRepository}）で読み書きする。
 */
@Component
public class RoleDirectory {

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    RoleDirectory(TenantJdbc db) {
        this.db = db;
    }

    /**
     * テナントの立場をすべて読む。
     *
     * @param tenant ログインしている人のテナント
     * @return 立場（表示順、同じなら立場コードの順）
     */
    public List<Role> findAll(TenantContext tenant) {
        return db.sql(tenant, "SELECT" + Role.COLUMNS + """
                  FROM t_user_roles r
                 WHERE r.tenant_code = :tenant
                 ORDER BY r.display_order, r.role_code
                """)
                .query((rs, n) -> Role.from(rs))
                .list();
    }

    /**
     * 立場コードで立場を探す。
     *
     * @param tenant   ログインしている人のテナント
     * @param roleCode 立場コード（大文字・小文字は区別しない。DB の照合順序による）
     * @return 立場。{@code roleCode} が空のときや、テナントにないコードのときは空
     */
    public Optional<Role> find(TenantContext tenant, String roleCode) {
        if (roleCode == null || roleCode.isBlank()) {
            return Optional.empty();
        }
        return db.sql(tenant, "SELECT" + Role.COLUMNS + """
                  FROM t_user_roles r
                 WHERE r.tenant_code = :tenant AND r.role_code = :roleCode
                """)
                .param("roleCode", roleCode)
                .query((rs, n) -> Role.from(rs))
                .optional();
    }
}
