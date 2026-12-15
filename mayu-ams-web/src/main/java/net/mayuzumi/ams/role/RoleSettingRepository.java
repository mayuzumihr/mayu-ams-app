package net.mayuzumi.ams.role;

import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;

/**
 * 立場の設定の画面のための、立場（{@code t_user_roles}）の読み書き。
 *
 * <p>ログインや画面の判定で立場を読むのは tenant パッケージの {@code RoleDirectory} で、ここは設定の画面の一覧・追加・変更・削除だけに使う。
 * 権限レベルの列をそのまま読み書きする（自分の {@link RoleRow}）。
 */
@Repository
class RoleSettingRepository {

    /** 削除の結果。 */
    enum RemoveResult {
        /** 削除した。 */
        REMOVED,
        /** その立場がない。 */
        NOT_FOUND,
        /** この立場のユーザーがいるので削除しない。 */
        IN_USE
    }

    /**
     * 立場の 1 行（設定の画面で扱う形）。
     *
     * @param roleCode                         立場コード
     * @param roleName                         名前
     * @param permissionLevel                  権限レベル（1〜6。{@link net.mayuzumi.ams.tenant.PermissionLevel}）
     * @param managesInstructors               講義担当者を操作できる（講義担当の追加・削除。見られる講義だけ）
     * @param assignableAsInstructor           講義を担当することができる
     * @param requiredAttrLevelStudentLists    学生別の出席率リスト（①②で共通）で必ず選ぶ属性の範囲（{@code attr_no} が 1〜この値。0 は指定なし）
     * @param requiredAttrLevelLectureLists    講義別の出席率リスト（③④で共通）の同じ値
     * @param requiredAttrLevelBulkDownload    ファイル操作の出席の一括ダウンロード【講義ごと】の同じ値（講義の属性）
     * @param requiredAttrLevelBulkDownloadStudents ファイル操作の出席の一括ダウンロード【学生ごと】の同じ値（学生の属性）
     * @param displayOrder                     表示順
     * @param users                            この立場のユーザーの数（読むときだけ。0 でなければ削除できない）
     * @param instructors                      そのうち講義担当になっている人の数（読むときだけ。0 でなければ「講義を担当することができる」を外せない）
     */
    record RoleRow(String roleCode, String roleName, int permissionLevel, boolean managesInstructors,
            boolean assignableAsInstructor, int requiredAttrLevelStudentLists, int requiredAttrLevelLectureLists,
            int requiredAttrLevelBulkDownload, int requiredAttrLevelBulkDownloadStudents, int displayOrder, int users,
            int instructors) {
    }

    private static final String SELECT = """
            SELECT r.role_code, r.role_name, r.permission_level, r.manages_instructors,
                   r.assignable_as_instructor, r.required_attr_level_student_lists,
                   r.required_attr_level_lecture_lists, r.required_attr_level_bulk_download,
                   r.required_attr_level_bulk_download_students, r.display_order,
                   (SELECT COUNT(*) FROM t_users u
                     WHERE u.tenant_code = r.tenant_code AND u.role_code = r.role_code) AS users,
                   (SELECT COUNT(DISTINCT li.user_id) FROM t_lecture_instructors li
                      JOIN t_users u ON u.tenant_code = li.tenant_code AND u.user_id = li.user_id
                     WHERE u.tenant_code = r.tenant_code AND u.role_code = r.role_code) AS instructors
              FROM t_user_roles r
            """;

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    RoleSettingRepository(TenantJdbc db) {
        this.db = db;
    }

    /**
     * テナントの立場をすべて読む。
     *
     * @param tenant ログインしている人のテナント
     * @return 立場（表示順、同じなら立場コードの順）。ユーザーの数と講義担当の人の数も入れる
     */
    List<RoleRow> findAll(TenantContext tenant) {
        return db.sql(tenant, SELECT + " WHERE r.tenant_code = :tenant ORDER BY r.display_order, r.role_code")
                .query(RoleRow.class)
                .list();
    }

    /**
     * 立場コードで立場を読む。
     *
     * @param tenant   ログインしている人のテナント
     * @param roleCode 立場コード（大文字・小文字は区別しない）
     * @return 立場。なければ空
     */
    Optional<RoleRow> findByCode(TenantContext tenant, String roleCode) {
        return db.sql(tenant, SELECT + " WHERE r.tenant_code = :tenant AND r.role_code = :roleCode")
                .param("roleCode", roleCode)
                .query(RoleRow.class)
                .optional();
    }

    /**
     * 立場を追加する。
     *
     * <p>値のチェックは画面の処理で行い、DB の確認制約（{@code chk_user_roles_*}）でも拒む。
     *
     * @param tenant ログインしている人のテナント
     * @param role   追加する立場（{@code users}・{@code instructors} は使わない）
     * @return 追加したら {@code true}。同じコードがすでにあれば追加せずに {@code false}
     */
    boolean insert(TenantContext tenant, RoleRow role) {
        try {
            return db.sql(tenant, """
                    INSERT INTO t_user_roles
                      (tenant_code, role_code, role_name, permission_level, manages_instructors,
                       assignable_as_instructor, required_attr_level_student_lists,
                       required_attr_level_lecture_lists, required_attr_level_bulk_download,
                       required_attr_level_bulk_download_students, display_order)
                    VALUES (:tenant, :roleCode, :roleName, :permissionLevel, :managesInstructors,
                            :assignableAsInstructor, :requiredAttrLevelStudentLists,
                            :requiredAttrLevelLectureLists, :requiredAttrLevelBulkDownload,
                            :requiredAttrLevelBulkDownloadStudents, :displayOrder)
                    """)
                    .param("roleCode", role.roleCode())
                    .param("roleName", role.roleName())
                    .param("permissionLevel", role.permissionLevel())
                    .param("managesInstructors", role.managesInstructors())
                    .param("assignableAsInstructor", role.assignableAsInstructor())
                    .param("requiredAttrLevelStudentLists", role.requiredAttrLevelStudentLists())
                    .param("requiredAttrLevelLectureLists", role.requiredAttrLevelLectureLists())
                    .param("requiredAttrLevelBulkDownload", role.requiredAttrLevelBulkDownload())
                    .param("requiredAttrLevelBulkDownloadStudents", role.requiredAttrLevelBulkDownloadStudents())
                    .param("displayOrder", role.displayOrder())
                    .update() == 1;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /**
     * 立場の名前・できること・必ず選ぶ属性の範囲・表示順を変える（コードは変えられない）。
     *
     * @param tenant ログインしている人のテナント
     * @param role   変えたあとの立場（{@code roleCode} で行を決める。{@code users}・{@code instructors} は使わない）
     * @return 変えたら {@code true}。その立場がなければ {@code false}
     */
    boolean update(TenantContext tenant, RoleRow role) {
        return db.sql(tenant, """
                UPDATE t_user_roles
                   SET role_name = :roleName, permission_level = :permissionLevel,
                       manages_instructors = :managesInstructors,
                       assignable_as_instructor = :assignableAsInstructor,
                       required_attr_level_student_lists = :requiredAttrLevelStudentLists,
                       required_attr_level_lecture_lists = :requiredAttrLevelLectureLists,
                       required_attr_level_bulk_download = :requiredAttrLevelBulkDownload,
                       required_attr_level_bulk_download_students = :requiredAttrLevelBulkDownloadStudents,
                       display_order = :displayOrder
                 WHERE tenant_code = :tenant AND role_code = :roleCode
                """)
                .param("roleCode", role.roleCode())
                .param("roleName", role.roleName())
                .param("permissionLevel", role.permissionLevel())
                .param("managesInstructors", role.managesInstructors())
                .param("assignableAsInstructor", role.assignableAsInstructor())
                .param("requiredAttrLevelStudentLists", role.requiredAttrLevelStudentLists())
                .param("requiredAttrLevelLectureLists", role.requiredAttrLevelLectureLists())
                .param("requiredAttrLevelBulkDownload", role.requiredAttrLevelBulkDownload())
                .param("requiredAttrLevelBulkDownloadStudents", role.requiredAttrLevelBulkDownloadStudents())
                .param("displayOrder", role.displayOrder())
                .update() == 1;
    }

    /**
     * 立場を削除する。この立場のユーザーがいれば削除しない。
     *
     * @param tenant   ログインしている人のテナント
     * @param roleCode 立場コード
     * @return 削除の結果
     */
    @Transactional
    RemoveResult remove(TenantContext tenant, String roleCode) {
        // 使っているかどうかだけ分かればよいので、1 件見つかったところで止める
        boolean used = db.sql(tenant, """
                SELECT 1
                  FROM t_users
                 WHERE tenant_code = :tenant AND role_code = :roleCode
                 LIMIT 1
                """)
                .param("roleCode", roleCode)
                .query(Integer.class)
                .optional()
                .isPresent();
        if (used) {
            return RemoveResult.IN_USE;
        }
        int removed = db.sql(tenant, """
                DELETE FROM t_user_roles
                 WHERE tenant_code = :tenant AND role_code = :roleCode
                """)
                .param("roleCode", roleCode)
                .update();
        return removed == 1 ? RemoveResult.REMOVED : RemoveResult.NOT_FOUND;
    }
}
