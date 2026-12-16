package net.mayuzumi.ams.tenant;

/**
 * 立場でできること（操作）の名前。
 *
 * <p>画面の処理は、立場の権限レベル（{@code t_user_roles.permission_level}）を直接読まず、
 * {@link CurrentUser#can(Permission)}・{@link CurrentUser#require(Permission)} でこの名前を使って聞く。
 * レベルとの対応は {@link Role#maxLevel(Permission)} の 1 か所だけに書く。
 *
 * <p>講義ごとの判定（その講義を見られるか、出席などを変えられるか）は、講義担当かどうかとあわせて {@code LectureGuard} で行う。
 */
public enum Permission {

    /** 設定（属性・属性の木・出席区分・立場）。 */
    SETTINGS_MANAGE,

    /** ユーザーの管理。 */
    USERS_MANAGE,
    /** アクセスログ（ログイン・画面を見た・変えた記録と、利用状況）を見る。 */
    ACCESS_LOGS_VIEW,

    /** 講義の登録・変更・削除（CSV ファイルのアップロードも）。 */
    LECTURES_EDIT,

    /** 学生の登録・変更・削除と年度の属性（CSV ファイルのアップロードも）。 */
    STUDENTS_EDIT,

    /**
     * 講義担当の追加・削除。
     *
     * <p>権限レベルでは決めず、役割の「講義担当者を操作できる」（{@code t_user_roles.manages_instructors}）で決める。
     * できるのは、その人が見られる講義だけ（{@code LectureGuard}）。
     */
    INSTRUCTORS_ASSIGN,

    /** 担当以外の講義の出席・実施日と時限・履修者を変える（出席の CSV も）。 */
    ALL_LECTURES_EDIT,

    /** 担当以外の講義を見る（出席率リスト ①〜④ の範囲も）。できなければ、講義担当になっている講義だけ。 */
    ALL_LECTURES_VIEW,

    /** すべての学生を見る（履修者の追加のエラーを理由ごとに分けて出すかも）。できなければ、担当の講義の履修者だけ。 */
    ALL_STUDENTS_VIEW,

    /** 講義担当になっている講義の出席・実施日と時限・履修者を変える（出席の CSV も）。できなければ、見るだけ。 */
    OWN_LECTURES_EDIT
}
