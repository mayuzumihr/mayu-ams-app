package net.mayuzumi.ams.status;

import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;
import net.mayuzumi.ams.tenant.UnrecordedStatusDirectory;

/**
 * 出席区分（{@code t_attendance_statuses}）の読み書き。出席区分の設定の画面で使う。
 */
@Repository
class AttendanceStatusRepository {

    /** 削除の結果。 */
    enum RemoveResult {
        /** 削除した。 */
        REMOVED,
        /** その出席区分がない。 */
        NOT_FOUND,
        /** 出席で使っているか、未入力の区分なので削除しない。 */
        IN_USE
    }

    /**
     * 出席区分の 1 行。
     *
     * @param statusCode       出席区分コード
     * @param statusName       名前（画面・リストの列の名前）
     * @param flags            集計での扱い（6 つのフラグ）
     * @param displayColor     画面で区分に付ける色（{@code #RRGGBB}。色を付けないときは {@code null}）
     * @param displayOrder     表示順
     * @param used             この区分の出席の行の数（0 でなければ削除できない）
     */
    record StatusRow(String statusCode, String statusName, StatusFlags flags, String displayColor, int displayOrder,
            int used) {
    }

    private final TenantJdbc db;
    private final UnrecordedStatusDirectory unrecorded;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db         DB の入口
     * @param unrecorded テナントの未入力の出席区分コード
     */
    AttendanceStatusRepository(TenantJdbc db, UnrecordedStatusDirectory unrecorded) {
        this.db = db;
        this.unrecorded = unrecorded;
    }

    /**
     * テナントの未入力の出席区分コード（{@code t_tenants.unrecorded_status_code}）を読む。
     *
     * @param tenant ログインしている人のテナント
     * @return 未入力の出席区分コード
     */
    String unrecordedCode(TenantContext tenant) {
        return unrecorded.code(tenant);
    }

    /**
     * テナントの出席区分をすべて読む。
     *
     * @param tenant ログインしている人のテナント
     * @return 出席区分（表示順、同じならコードの順）。使っている出席の行の数も入れる
     */
    List<StatusRow> findAll(TenantContext tenant) {
        return db.sql(tenant, """
                SELECT st.status_code, st.status_name, st.counts_as_required, st.counts_as_attended,
                       st.counts_as_absent, st.counts_as_late, st.counts_as_early, st.counts_as_unrecorded,
                       st.display_color, st.display_order,
                       (SELECT COUNT(*) FROM t_attendances a
                         WHERE a.tenant_code = st.tenant_code AND a.status_code = st.status_code) AS used
                  FROM t_attendance_statuses st
                 WHERE st.tenant_code = :tenant
                 ORDER BY st.display_order, st.status_code
                """)
                .query((rs, n) -> new StatusRow(rs.getString("status_code"), rs.getString("status_name"),
                        new StatusFlags(rs.getBoolean("counts_as_required"), rs.getBoolean("counts_as_attended"),
                                rs.getBoolean("counts_as_absent"), rs.getBoolean("counts_as_late"),
                                rs.getBoolean("counts_as_early"), rs.getBoolean("counts_as_unrecorded")),
                        rs.getString("display_color"), rs.getInt("display_order"), rs.getInt("used")))
                .list();
    }

    /**
     * 出席区分を追加する。
     *
     * @param tenant ログインしている人のテナント
     * @param status 追加する出席区分（{@code used} は使わない）
     * @return 追加したら {@code true}。同じコードがすでにあれば追加せずに {@code false}
     */
    boolean insert(TenantContext tenant, StatusRow status) {
        try {
            return db.sql(tenant, """
                    INSERT INTO t_attendance_statuses
                      (tenant_code, status_code, status_name, counts_as_required, counts_as_attended,
                       counts_as_absent, counts_as_late, counts_as_early, counts_as_unrecorded,
                       display_color, display_order)
                    VALUES (:tenant, :statusCode, :statusName, :countsAsRequired, :countsAsAttended,
                            :countsAsAbsent, :countsAsLate, :countsAsEarly, :countsAsUnrecorded,
                            :displayColor, :displayOrder)
                    """)
                    .param("statusCode", status.statusCode())
                    .param("statusName", status.statusName())
                    .param("countsAsRequired", status.flags().countsAsRequired())
                    .param("countsAsAttended", status.flags().countsAsAttended())
                    .param("countsAsAbsent", status.flags().countsAsAbsent())
                    .param("countsAsLate", status.flags().countsAsLate())
                    .param("countsAsEarly", status.flags().countsAsEarly())
                    .param("countsAsUnrecorded", status.flags().countsAsUnrecorded())
                    .param("displayColor", status.displayColor())
                    .param("displayOrder", status.displayOrder())
                    .update() == 1;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /**
     * 出席区分の名前・集計での扱い・表示色・表示順を変える（コードは変えられない）。
     *
     * <p>フラグの組み合わせ（両方には付けられない組）と、未入力の区分の「未入力として数える」を外していないこと
     * （{@link #isUnrecorded}）は、コントローラーが確かめてから呼ぶ。
     * 念のため、未入力の行の「未入力として数える」は、送られてきた値に関係なく TRUE にする
     * （未入力かどうかは、URL の文字ではなく、登録されているコードで比べる）。
     *
     * @param tenant ログインしている人のテナント
     * @param status 変えたあとの出席区分（{@code statusCode} で行を決める。{@code used} は使わない）
     * @return 変えたら {@code true}。その出席区分がなければ {@code false}
     */
    boolean update(TenantContext tenant, StatusRow status) {
        return db.sql(tenant, """
                UPDATE t_attendance_statuses
                   SET status_name = :statusName, counts_as_required = :countsAsRequired,
                       counts_as_attended = :countsAsAttended, counts_as_absent = :countsAsAbsent,
                       counts_as_late = :countsAsLate, counts_as_early = :countsAsEarly,
                       counts_as_unrecorded = CASE WHEN status_code = (SELECT tn.unrecorded_status_code
                                                                         FROM t_tenants tn
                                                                        WHERE tn.tenant_code = :tenant)
                                                   THEN TRUE ELSE :countsAsUnrecorded END,
                       display_color = :displayColor, display_order = :displayOrder
                 WHERE tenant_code = :tenant AND status_code = :statusCode
                """)
                .param("statusCode", status.statusCode())
                .param("statusName", status.statusName())
                .param("countsAsRequired", status.flags().countsAsRequired())
                .param("countsAsAttended", status.flags().countsAsAttended())
                .param("countsAsAbsent", status.flags().countsAsAbsent())
                .param("countsAsLate", status.flags().countsAsLate())
                .param("countsAsEarly", status.flags().countsAsEarly())
                .param("countsAsUnrecorded", status.flags().countsAsUnrecorded())
                .param("displayColor", status.displayColor())
                .param("displayOrder", status.displayOrder())
                .update() == 1;
    }

    /**
     * 出席区分が未入力の区分かを、登録されているコードで判定する。
     *
     * <p>DB は全角・末尾の空白などだけが違うコードを同じとみなすので、画面から来た文字ではなく、登録されているコードで比べる
     * （画面から来た文字で比べると、全角のコードなどで未入力の決まりをすり抜けられる）。
     *
     * @param tenant     ログインしている人のテナント
     * @param statusCode 出席区分コード（画面から来たもの。DB が同じとみなす別の書き方でもよい）
     * @return 未入力なら {@code true}。その区分がない・未入力でなければ {@code false}
     */
    boolean isUnrecorded(TenantContext tenant, String statusCode) {
        return registeredCode(tenant, statusCode).filter(unrecorded.code(tenant)::equalsIgnoreCase).isPresent();
    }

    // 画面から来たコードの、登録されている形（なければ空）
    private Optional<String> registeredCode(TenantContext tenant, String statusCode) {
        return db.sql(tenant, """
                SELECT status_code
                  FROM t_attendance_statuses
                 WHERE tenant_code = :tenant AND status_code = :statusCode
                """)
                .param("statusCode", statusCode)
                .query(String.class)
                .optional();
    }

    /**
     * 出席区分を削除する。未入力の区分と、出席で使っている区分は削除しない。
     *
     * <p>未入力かどうかは、登録されているコードを読んでから比べる
     * （DB は全角・末尾の空白などだけが違うコードを同じとみなすので、画面から来た文字で比べると、全角のコードで未入力を削除できてしまう）。
     *
     * @param tenant     ログインしている人のテナント
     * @param statusCode 出席区分コード（画面から来たもの。DB が同じとみなす別の書き方でもよい）
     * @return 削除の結果（その区分がなければ {@link RemoveResult#NOT_FOUND}）
     */
    @Transactional
    RemoveResult remove(TenantContext tenant, String statusCode) {
        // DB は全角・末尾の空白などだけが違うコードを同じとみなすので、未入力かどうかは、登録されているコードで比べる
        Optional<String> registered = registeredCode(tenant, statusCode);
        if (registered.isEmpty()) {
            return RemoveResult.NOT_FOUND;
        }
        if (unrecorded.isUnrecorded(tenant, registered.get())) {
            return RemoveResult.IN_USE;
        }
        // 使っているかどうかだけ分かればよいので、1 件見つかったところで止める
        boolean used = db.sql(tenant, """
                SELECT 1
                  FROM t_attendances
                 WHERE tenant_code = :tenant AND status_code = :statusCode
                 LIMIT 1
                """)
                .param("statusCode", statusCode)
                .query(Integer.class)
                .optional()
                .isPresent();
        if (used) {
            return RemoveResult.IN_USE;
        }
        int removed = db.sql(tenant, """
                DELETE FROM t_attendance_statuses
                 WHERE tenant_code = :tenant AND status_code = :statusCode
                """)
                .param("statusCode", statusCode)
                .update();
        return removed == 1 ? RemoveResult.REMOVED : RemoveResult.NOT_FOUND;
    }
}
