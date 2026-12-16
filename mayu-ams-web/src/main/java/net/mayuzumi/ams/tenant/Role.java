package net.mayuzumi.ams.tenant;

import java.io.Serializable;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * ユーザーの立場（{@code t_user_roles} の 1 行）。1 人に 1 つ。
 *
 * <p>名前と、立場でできることは、テナントごとに {@code t_user_roles} で決める。アプリは立場コードで判定せず、権限レベル（{@link PermissionLevel}）で判定する。
 * レベルと操作の対応は {@link #maxLevel(Permission)} だけに書き、tenant パッケージの外からは権限レベルの列を呼ばない（ArchitectureTest で確かめる）。
 *
 * <p>{@link CurrentUser} の一部としてセッションに保存するので {@link Serializable} にする
 * （record なので、列が変わる前のセッションも読める。足りない権限レベルは 0〈どの操作もできない〉、足りない真偽値は {@code false}、
 * 足りない数は 0 になり、リクエストのたびに読み直す）。
 *
 * @param code                             立場コード（{@code t_user_roles.role_code}）
 * @param label                            画面に表示する名前（{@code t_user_roles.role_name}）
 * @param permissionLevel                  権限レベル（{@code t_user_roles.permission_level}。1〜6、小さいほど強い。{@link PermissionLevel}）
 * @param managesInstructors               講義担当者を操作できる（{@code t_user_roles.manages_instructors}。
 *                                         講義担当の追加・削除。権限レベルとは別に決める）
 * @param assignableAsInstructor           講義を担当することができる（{@code t_user_roles.assignable_as_instructor}）
 * @param requiredAttrLevelStudentLists    学生別の出席率リスト（① 学生別 / 講義全体・② 学生別 / 講義ごとで共通）で、必ず選ぶ属性の範囲
 *                                         （{@code t_user_roles.required_attr_level_student_lists}。{@code attr_no} が 1〜この値の属性をすべて。0 は指定なし）
 * @param requiredAttrLevelLectureLists    講義別の出席率リスト（③ 講義別 / 学生全体・④ 講義別 / 学生ごとで共通）の同じ値
 *                                         （{@code t_user_roles.required_attr_level_lecture_lists}）
 * @param requiredAttrLevelBulkDownload    ファイル操作の出席の一括ダウンロード【講義ごと】の同じ値（講義の属性の {@code attr_no}。
 *                                         {@code t_user_roles.required_attr_level_bulk_download}。2026-12-02 に足した）
 * @param requiredAttrLevelBulkDownloadStudents ファイル操作の出席の一括ダウンロード【学生ごと】の同じ値（学生の属性の {@code attr_no}。
 *                                         {@code t_user_roles.required_attr_level_bulk_download_students}。2026-12-07 に足した）
 */
public record Role(String code, String label, int permissionLevel, boolean managesInstructors,
        boolean assignableAsInstructor, int requiredAttrLevelStudentLists, int requiredAttrLevelLectureLists,
        int requiredAttrLevelBulkDownload, int requiredAttrLevelBulkDownloadStudents) implements Serializable {

    /** 立場の列（{@code t_user_roles} の別名 {@code r}）。SELECT にこれを入れ、{@link #from(ResultSet)} で読む。 */
    public static final String COLUMNS = """
             r.role_code, r.role_name, r.permission_level, r.manages_instructors,
             r.assignable_as_instructor, r.required_attr_level_student_lists, r.required_attr_level_lecture_lists,
             r.required_attr_level_bulk_download, r.required_attr_level_bulk_download_students
            """;

    /**
     * {@link #COLUMNS} で読んだ行から作る。
     *
     * @param rs 今の行に、{@link #COLUMNS} の列がある結果
     * @return 立場
     * @throws SQLException 列が読めなかったとき
     */
    public static Role from(ResultSet rs) throws SQLException {
        return new Role(rs.getString("role_code"), rs.getString("role_name"), rs.getInt("permission_level"),
                rs.getBoolean("manages_instructors"), rs.getBoolean("assignable_as_instructor"),
                rs.getInt("required_attr_level_student_lists"), rs.getInt("required_attr_level_lecture_lists"),
                rs.getInt("required_attr_level_bulk_download"), rs.getInt("required_attr_level_bulk_download_students"));
    }

    /**
     * この操作ができるかを判定する。
     *
     * <p>権限レベルが 1 から {@link #maxLevel(Permission)} までならできる（1〜6 でない値は、どの操作もできない）。
     * ただし、講義担当の追加・削除（{@link Permission#INSTRUCTORS_ASSIGN}）は、権限レベルでは決めず、
     * 「講義担当者を操作できる」（{@link #managesInstructors()}）で決める（どの講義でできるかは {@code LectureGuard} で、見られる講義だけ）。
     * 画面の処理は列を直接読まず、{@link CurrentUser#can(Permission)}・{@link CurrentUser#require(Permission)} で聞く。
     *
     * @param permission 操作
     * @return できれば {@code true}
     */
    public boolean can(Permission permission) {
        if (PermissionLevel.of(permissionLevel).isEmpty()) {
            return false;
        }
        if (permission == Permission.INSTRUCTORS_ASSIGN) {
            return managesInstructors;
        }
        return permissionLevel <= maxLevel(permission);
    }

    /**
     * 権限レベルだけを決めた仮の役割を作る（立場の設定の画面の、レベルごとにできることの表に使う）。
     *
     * <p>コード・名前は空、「講義担当者を操作できる」はなし、「講義を担当することができる」はあり、
     * リストで必ず選ぶ属性は 0（指定なし）。権限レベルでできる操作を {@link #can(Permission)} で聞くためだけに使う。
     *
     * @param level 権限レベル
     * @return 仮の役割
     */
    public static Role ofLevel(PermissionLevel level) {
        return new Role("", "", level.value(), false, true, 0, 0, 0, 0);
    }

    /**
     * この操作ができる、いちばん弱い権限レベルを返す。
     *
     * <p>レベルと操作の対応は、ここだけに書く（上のレベルは下のレベルのできることをすべて持つ）。
     * 講義・学生のデータの変更（{@link Permission#LECTURES_EDIT}・{@link Permission#STUDENTS_EDIT}）の処理は、
     * その講義・学生を見られるかを確かめないので、そのレベルは、すべての講義・学生を見られるレベル
     * （{@link Permission#ALL_LECTURES_VIEW}・{@link Permission#ALL_STUDENTS_VIEW}）の中に入れておく（{@code PermissionTest} で確かめる）。
     * 対応を変えたら、{@link PermissionLevel} の名前と説明の文も見直す。
     * SQL で権限レベルを比べるとき（講義担当の名前の「（参照のみ）」など）も、レベルの値を SQL に書かず、この値を使う
     * （コードの定数なので、SQL に埋め込んでよい）。
     *
     * @param permission 操作（レベルで決める操作だけ）
     * @return 権限レベルの値（この値以下のレベルならできる）
     * @throws IllegalArgumentException レベルで決めない操作（講義担当の追加・削除〈{@link Permission#INSTRUCTORS_ASSIGN}〉。
     *                                  「講義担当者を操作できる」で決める）を渡したとき
     */
    public static int maxLevel(Permission permission) {
        return switch (permission) {
            case SETTINGS_MANAGE, USERS_MANAGE, ACCESS_LOGS_VIEW -> PermissionLevel.ALL_MENUS.value();
            case LECTURES_EDIT, STUDENTS_EDIT -> PermissionLevel.EDIT_LECTURES_STUDENTS.value();
            case ALL_LECTURES_EDIT -> PermissionLevel.EDIT_ALL_LECTURES.value();
            case ALL_LECTURES_VIEW, ALL_STUDENTS_VIEW -> PermissionLevel.VIEW_ALL_LECTURES.value();
            case OWN_LECTURES_EDIT -> PermissionLevel.EDIT_OWN_LECTURES.value();
            case INSTRUCTORS_ASSIGN -> throw new IllegalArgumentException("権限レベルで決めない操作です: " + permission);
        };
    }

    /**
     * 同じ立場かを判定する（立場コードで比べる、名前や権限は比べない）。
     *
     * @param other 比べる立場
     * @return 立場コードが同じなら {@code true}。{@code other} が {@code null} なら {@code false}
     */
    public boolean is(Role other) {
        return other != null && code.equals(other.code);
    }
}
