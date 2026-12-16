package net.mayuzumi.ams.report;

import java.util.Arrays;
import java.util.Optional;

import net.mayuzumi.ams.attribute.AttributeTarget;
import net.mayuzumi.ams.csvjob.CsvKind;
import net.mayuzumi.ams.tenant.Role;

/**
 * 時限出席リストの種類（上部メニュー「リスト」のサブメニュー、①〜④）。
 *
 * <p>画面の名前は {@link #title()} で、サブメニュー（{@code fragments/layout}）にも同じ名前を書いている。
 * 学生系（①②）は学生の属性、講義系（③④）は講義の属性で絞り込む。
 */
enum RateList implements CsvKind {

    /** ① 学生別 / 講義全体：学生ごとに、履修したすべての講義をまとめた時限出席率。 */
    STUDENTS_SUMMARY("students-summary", "時限出席率リスト 【学生別 / 講義全体】", "学生ごとに、履修したすべての講義をまとめた時限出席率",
            "講義全体", "すべての講義をまとめた時限出席率", AttributeTarget.STUDENT, false),
    /** ② 学生別 / 講義ごと：学生ごとに、履修した講義ごとの時限出席率。 */
    STUDENT_LECTURES("student-lectures", "時限出席率リスト 【学生別 / 講義ごと】", "学生ごとに、履修した講義ごとの時限出席率",
            "講義ごと", "履修した講義ごとの時限出席率", AttributeTarget.STUDENT, true),
    /** ③ 講義別 / 学生全体：講義ごとに、すべての履修者をまとめた時限出席率（履修者数も出す）。 */
    LECTURES_SUMMARY("lectures-summary", "時限出席率リスト 【講義別 / 学生全体】", "講義ごとに、すべての履修者をまとめた時限出席率",
            "学生全体", "すべての学生をまとめた時限出席率", AttributeTarget.LECTURE, false),
    /** ④ 講義別 / 学生ごと：講義ごとに、履修者ごとの時限出席率。 */
    LECTURE_STUDENTS("lecture-students", "時限出席率リスト 【講義別 / 学生ごと】", "講義ごとに、履修者ごとの時限出席率",
            "学生ごと", "履修した学生ごとの時限出席率", AttributeTarget.LECTURE, true);

    private final String path;
    private final String title;
    private final String description;
    private final String menuLabel;
    private final String menuNote;
    private final AttributeTarget target;
    private final boolean pairs;

    RateList(String path, String title, String description, String menuLabel, String menuNote, AttributeTarget target,
            boolean pairs) {
        this.path = path;
        this.title = title;
        this.description = description;
        this.menuLabel = menuLabel;
        this.menuNote = menuNote;
        this.target = target;
        this.pairs = pairs;
    }

    /**
     * URL の名前を返す。
     *
     * @return {@code /lists/} のあとの部分（例：students-summary）
     */
    public String path() {
        return path;
    }

    /**
     * ログに書く名前を返す（CSV の処理の種類として、{@link CsvKind}）。
     *
     * @return 例：「時限出席リストの CSV（students-summary）」
     */
    @Override
    public String logName() {
        return "時限出席リストの CSV（" + path + "）";
    }

    /**
     * 画面の名前を返す。
     *
     * @return 例：「時限出席率リスト 【学生別 / 講義全体】」
     */
    public String title() {
        return title;
    }

    /**
     * 画面の説明を返す。
     *
     * @return リストの中身の説明（各リストの画面に出す）
     */
    public String description() {
        return description;
    }

    /**
     * リストのメニュー画面（{@code /lists}）のリンクの名前を返す。
     *
     * <p>メニュー画面は「学生別リスト」「講義別リスト」（{@link #target()} ごと）に分けて出すので、その中での短い名前にする。
     *
     * @return 例：「講義全体」
     */
    public String menuLabel() {
        return menuLabel;
    }

    /**
     * リストのメニュー画面（{@code /lists}）で、リンクの右に出す説明を返す。
     *
     * @return 例：「すべての講義をまとめた時限出席率」
     */
    public String menuNote() {
        return menuNote;
    }

    /**
     * 絞り込みに使う属性の対象を返す。
     *
     * @return 学生系は {@link AttributeTarget#STUDENT}、講義系は {@link AttributeTarget#LECTURE}
     */
    public AttributeTarget target() {
        return target;
    }

    /**
     * 学生系のリストかを判定する。
     *
     * @return ①② なら {@code true}
     */
    public boolean studentFirst() {
        return target == AttributeTarget.STUDENT;
    }

    /**
     * 1 行が「学生 × 講義」のリストかを判定する。
     *
     * @return ②④ なら {@code true}
     */
    public boolean pairs() {
        return pairs;
    }

    /**
     * 1 行が学生ごとの集計かを判定する（集計の単位に学籍番号が入るか）。
     *
     * @return ①②④ なら {@code true}
     */
    public boolean perStudent() {
        return studentFirst() || pairs;
    }

    /**
     * 1 行が講義ごとの集計かを判定する（集計の単位に講義コードが入るか）。
     *
     * @return ②③④ なら {@code true}
     */
    public boolean perLecture() {
        return !studentFirst() || pairs;
    }

    /**
     * 履修者数の列を出すリストかを判定する。
     *
     * @return ③ なら {@code true}
     */
    public boolean countsStudents() {
        return this == LECTURES_SUMMARY;
    }

    /**
     * このリストを作るときに、立場が必ず選ぶ属性の範囲を返す（{@code t_user_roles} の {@code required_attr_level_student_lists}・{@code required_attr_level_lecture_lists}）。
     *
     * <p>学生別（①②）は {@code required_attr_level_student_lists}、講義別（③④）は {@code required_attr_level_lecture_lists} で、それぞれ共通（2026-12-02 に 4 つから 2 つにした）。
     *
     * <p>{@code attr_no} が 1〜この値で定義のある属性を、すべて選ばないと結果を出さない（{@code RateListController}）。
     * 値が小さいほど広い範囲でまとめて作れ、大きいほど細かい範囲ごとにしか作れない。
     *
     * @param role ログインしている人の立場
     * @return 属性の範囲（0 は指定なし）
     */
    public int requiredAttrLevel(Role role) {
        return switch (this) {
            // 学生別（①②）・講義別（③④）で、それぞれ共通の値（2026-12-02 に 4 つから 2 つにした）
            case STUDENTS_SUMMARY, STUDENT_LECTURES -> role.requiredAttrLevelStudentLists();
            case LECTURES_SUMMARY, LECTURE_STUDENTS -> role.requiredAttrLevelLectureLists();
        };
    }

    /**
     * URL の名前からリストの種類を探す。
     *
     * @param path {@code /lists/} のあとの部分
     * @return リストの種類。なければ空
     */
    static Optional<RateList> fromPath(String path) {
        return Arrays.stream(values()).filter(l -> l.path.equals(path)).findFirst();
    }
}
