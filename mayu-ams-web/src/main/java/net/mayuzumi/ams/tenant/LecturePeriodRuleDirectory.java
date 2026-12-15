package net.mayuzumi.ams.tenant;

import org.springframework.stereotype.Component;

/**
 * テナントの講義の時限のルール（{@code t_tenants.lecture_period_max_value}）を読む。
 *
 * <p>設定の変更がすぐ反映されるように、入力をチェックするたびに読む（テナントのデータはキャッシュしない）。
 * プログラムに時限の数を書かない。
 */
@Component
public class LecturePeriodRuleDirectory {

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    LecturePeriodRuleDirectory(TenantJdbc db) {
        this.db = db;
    }

    /**
     * 時限の最大番号（1 日の最後の時限）を読む。
     *
     * <p>実施日・時限は 1 限からこの時限まで登録できる（画面の追加・変更と、出席の CSV ファイルで確かめる）。
     *
     * @param tenant ログインしている人のテナント
     * @return 時限の最大番号（1 以上。NEEC は 10）
     */
    public int maxPeriodNo(TenantContext tenant) {
        return db.sql(tenant, """
                SELECT lecture_period_max_value
                  FROM t_tenants
                 WHERE tenant_code = :tenant
                """)
                .query(Integer.class)
                .single();
    }
}
