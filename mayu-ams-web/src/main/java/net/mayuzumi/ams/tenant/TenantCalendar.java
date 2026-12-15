package net.mayuzumi.ams.tenant;

import java.time.LocalDate;

import org.springframework.stereotype.Component;

/**
 * 今日の日付から決まる値。
 *
 * <p>時刻は Java で作らず、DB の {@code CURDATE()}・{@code NOW()} で決める（DB の時刻は日本時間。アプリの動く機械の時刻帯によらない）。
 * テナントの条件を付けるため、{@code t_tenants} の行から読む。
 */
@Component
public class TenantCalendar {

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    TenantCalendar(TenantJdbc db) {
        this.db = db;
    }

    /**
     * 今の年度を返す（4 月から翌年 3 月まで、例：2027 年 2 月は 2026）。
     *
     * <p>CSV のテンプレートファイルの見本の行に使う。
     *
     * @param tenant ログインしている人のテナント
     * @return 今の年度（西暦）
     */
    public int currentFiscalYear(TenantContext tenant) {
        return db.sql(tenant, """
                SELECT YEAR(CURDATE() - INTERVAL 3 MONTH)
                  FROM t_tenants
                 WHERE tenant_code = :tenant
                """)
                .query(Integer.class)
                .single();
    }

    /**
     * ダウンロードするファイルの名前に付ける、今の日時を返す。
     *
     * <p>日時は Java で作らず、DB の {@code NOW()}（日本時間）を使う（Cloud Run の時刻は UTC のため）。
     * 出席率リストを含む、すべての CSV のダウンロードで使う。
     *
     * @param tenant ログインしている人のテナント
     * @return DB の {@code NOW()} を {@code yyyyMMdd-HHmmss} の形にしたもの（例：20261109-173000）
     */
    public String downloadTime(TenantContext tenant) {
        return db.sql(tenant, """
                SELECT DATE_FORMAT(NOW(), '%Y%m%d-%H%i%s')
                  FROM t_tenants
                 WHERE tenant_code = :tenant
                """)
                .query(String.class)
                .single();
    }

    /**
     * 今日の日付を返す。
     *
     * <p>出席の CSV のテンプレートファイルの見本の行に使う（講義に時限がないとき）。
     *
     * @param tenant ログインしている人のテナント
     * @return DB の {@code CURDATE()}
     */
    public LocalDate today(TenantContext tenant) {
        return db.sql(tenant, """
                SELECT CURDATE()
                  FROM t_tenants
                 WHERE tenant_code = :tenant
                """)
                .query(LocalDate.class)
                .single();
    }
}
