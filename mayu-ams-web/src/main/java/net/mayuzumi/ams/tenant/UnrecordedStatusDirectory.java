package net.mayuzumi.ams.tenant;

import java.util.Optional;

import org.springframework.stereotype.Component;

/**
 * テナントの未入力の出席区分コード（{@code t_tenants.unrecorded_status_code}）を読む。
 *
 * <p>未入力の区分は、出席の初期値（出席の行がない学生・時限に出す区分、時限・履修者を追加したときに作る行の区分）で、削除できない。
 * 出席の行がない時限は、この区分の行のフラグで数える。プログラムにコードを書かない。
 * 設定の変更がすぐ反映されるように、使うたびに読む（テナントのデータはキャッシュしない）。
 * SQL の中では、このクラスを使わず {@code t_tenants} を結んで読む。
 * 外部キーは付けていないので、未入力の区分の行（{@code t_attendance_statuses}）がないこともある。
 * そのときは、未入力の行を作る操作（時限の追加、時限のある講義への履修者の追加、時限を足す出席の CSV、時限のコピー）を、
 * 書き込む前に {@link #missingError} で止める（止めないと出席の外部キーで断られ、エラー画面になる）。
 */
@Component
public class UnrecordedStatusDirectory {

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    UnrecordedStatusDirectory(TenantJdbc db) {
        this.db = db;
    }

    /**
     * 未入力の出席区分コードを読む。
     *
     * @param tenant ログインしている人のテナント
     * @return 未入力の出席区分コード（NEEC は {@code 000}）
     */
    public String code(TenantContext tenant) {
        return db.sql(tenant, """
                SELECT unrecorded_status_code
                  FROM t_tenants
                 WHERE tenant_code = :tenant
                """)
                .query(String.class)
                .single();
    }

    /**
     * コードが未入力の区分かを判定する（大文字・小文字は区別しない）。
     *
     * @param tenant     ログインしている人のテナント
     * @param statusCode 出席区分コード
     * @return 未入力の区分なら {@code true}
     */
    public boolean isUnrecorded(TenantContext tenant, String statusCode) {
        return code(tenant).equalsIgnoreCase(statusCode);
    }

    /**
     * 未入力の区分が出席区分に登録されていなければ、操作を止める理由の文を返す。
     *
     * <p>文は「未入力の出席区分（999）が出席区分に登録されていないため、（してないこと）。システム管理者に連絡してください。」の形。
     *
     * @param tenant  ログインしている人のテナント
     * @param notDone 止めた操作（例：「時限を追加していません」。「。」は付けない）
     * @return 登録されていなければ理由の文。登録されていれば空
     */
    public Optional<String> missingError(TenantContext tenant, String notDone) {
        String code = code(tenant);
        boolean registered = db.sql(tenant, """
                SELECT COUNT(*)
                  FROM t_attendance_statuses
                 WHERE tenant_code = :tenant AND status_code = :statusCode
                """)
                .param("statusCode", code)
                .query(Integer.class)
                .single() > 0;
        return registered ? Optional.empty()
                : Optional.of("未入力の出席区分（" + code + "）が出席区分に登録されていないため、" + notDone
                        + "。システム管理者に連絡してください。");
    }
}
