package net.mayuzumi.ams.csvjob;

import org.springframework.stereotype.Component;

import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;

/**
 * 同じ人の CSV の処理は、同時に 1 つだけにするロック（出席率リストの CSV など、すべての種類で共通）。
 *
 * <p>MariaDB の名前付きロック（{@code GET_LOCK}）を、待たずに取る。名前はテナントと小文字にしたユーザー ID の MD5 から作る。
 * ロックは DB にあるので、アプリのインスタンスが複数あっても効き、接続が切れたときも DB が外す。
 *
 * <p>名前付きロックは DB の接続ごとに効くので、取るのと外すのは同じ接続にする（呼ぶ側が、1 つのトランザクションの中で呼ぶ）。
 * 名前は、出席率リストの CSV だけで使っていたときのまま（{@code ams-rate-csv-…}。デプロイの切り替えのときも、前のアプリと共通に効くように）。
 */
@Component
public class CsvUserLock {

    // ロックの名前（64 文字まで。ユーザー ID は大文字・小文字を区別しないので小文字にしてから MD5 にする）
    private static final String NAME = "CONCAT('ams-rate-csv-', MD5(CONCAT(:tenant, '/', LOWER(:user))))";

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    CsvUserLock(TenantJdbc db) {
        this.db = db;
    }

    /**
     * ロックを待たずに取る（呼ぶ側のトランザクションの中で呼び、同じトランザクションの中で {@link #release} する）。
     *
     * @param tenant ログインしている人のテナント
     * @param userId ログインしている人のユーザー ID
     * @return 取れたら {@code true}。同じ人のほかの処理が持っていれば {@code false}
     */
    public boolean tryLock(TenantContext tenant, String userId) {
        Integer locked = db.sql(tenant, "SELECT GET_LOCK(" + NAME + ", 0)")
                .param("user", userId)
                .query(Integer.class)
                .optional()
                .orElse(null);
        return locked != null && locked == 1;
    }

    /**
     * ロックを外す（{@link #tryLock} と同じ接続で呼ぶ）。
     *
     * @param tenant ログインしている人のテナント
     * @param userId ログインしている人のユーザー ID
     */
    public void release(TenantContext tenant, String userId) {
        db.sql(tenant, "SELECT RELEASE_LOCK(" + NAME + ")")
                .param("user", userId)
                .query(Integer.class)
                .optional();
    }

    /**
     * 同じ人の処理を、今ほかで動かしているかを返す（ロックは取らない。押したときに理由を正しく出すため）。
     *
     * <p>押したあとに動き始めることもあるので、動かすかどうかは {@link #tryLock} で決める。
     *
     * @param tenant ログインしている人のテナント
     * @param userId ログインしている人のユーザー ID
     * @return 動かしていれば {@code true}
     */
    public boolean busy(TenantContext tenant, String userId) {
        Integer free = db.sql(tenant, "SELECT IS_FREE_LOCK(" + NAME + ")")
                .param("user", userId)
                .query(Integer.class)
                .optional()
                .orElse(null);
        return free == null || free != 1;
    }
}
