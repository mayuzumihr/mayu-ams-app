package net.mayuzumi.ams.tenant;

import java.util.Arrays;
import java.util.Optional;

/**
 * 立場の権限レベル（{@code t_user_roles.permission_level}。1〜6）。
 *
 * <p>番号が小さいほど強く、上のレベルは下のレベルのできることをすべて持つ。
 * レベルとできる操作（{@link Permission}）の対応は {@link Role#maxLevel(Permission)} の 1 か所だけに書く。
 * ここには、画面（立場の設定）に出す名前と説明だけを持つ。値が DB の確認制約 {@code chk_user_roles_level} と同じことは
 * {@code PermissionLevelTest} で確かめる。
 *
 * <p>名前と説明は手で書いた文なので、{@link Role#maxLevel(Permission)} の対応を変えたら、ここの文も見直す
 * （立場の設定の画面の「できることの表」は {@link Role#can(Permission)} から作るので、直さなくてよい）。
 */
public enum PermissionLevel {

    /** 1：すべてのメニュー（設定・ユーザーの管理も）。 */
    ALL_MENUS(1, "すべてのメニュー",
            "すべてのメニューと機能を使えます（属性・出席区分・役割の設定と、ユーザーの管理、アクセスログも）。"),

    /** 2：講義・学生のデータの追加・変更・削除。 */
    EDIT_LECTURES_STUDENTS(2, "講義・学生の追加・変更・削除",
            "講義と学生のデータの登録・変更・削除ができます。設定とユーザーの管理はできません。"),

    /** 3：すべての講義の出席の入力。 */
    EDIT_ALL_LECTURES(3, "すべての講義の出席を入力",
            "すべての講義・学生を見て、すべての講義の出席を入力できます。講義・学生のデータそのものは変えられません。"),

    /** 4：担当の講義の出席の入力と、担当以外の講義の参照。 */
    VIEW_ALL_LECTURES(4, "担当以外の講義を参照",
            "担当の講義の出席を入力できます。担当以外の講義は、出席も含めて見るだけです（時限出席率リストは、すべての講義で数えます）。"),

    /** 5：担当の講義の出席の入力だけ。 */
    EDIT_OWN_LECTURES(5, "担当の講義の出席を入力",
            "担当の講義とその履修者だけを扱い、出席を入力できます。担当以外の講義は見えません（時限出席率リストも、担当の講義だけで数えます）。"),

    /** 6：担当の講義の参照だけ。 */
    VIEW_OWN_LECTURES(6, "担当の講義を参照のみ",
            "担当の講義とその履修者を見るだけです。出席の入力、実施日・時限と履修者の追加・削除、出席の CSV はできません。担当以外の講義は見えません。");

    /** 立場を追加するときの初期値（5：担当の講義の出席を入力）。 */
    public static final PermissionLevel DEFAULT = EDIT_OWN_LECTURES;

    private final int value;
    private final String label;
    private final String description;

    PermissionLevel(int value, String label, String description) {
        this.value = value;
        this.label = label;
        this.description = description;
    }

    /**
     * DB の値を返す。
     *
     * @return {@code t_user_roles.permission_level} の値（1〜6）
     */
    public int value() {
        return value;
    }

    /**
     * 画面に出す短い名前を返す。
     *
     * @return 名前（例：「すべてのメニュー」）
     */
    public String label() {
        return label;
    }

    /**
     * 画面に出す説明を返す。
     *
     * @return できることの説明（「。」で終わる文）
     */
    public String description() {
        return description;
    }

    /**
     * DB の値からレベルを探す。
     *
     * @param value {@code t_user_roles.permission_level} の値
     * @return レベル。1〜6 でなければ空
     */
    public static Optional<PermissionLevel> of(int value) {
        return Arrays.stream(values()).filter(l -> l.value == value).findFirst();
    }
}
