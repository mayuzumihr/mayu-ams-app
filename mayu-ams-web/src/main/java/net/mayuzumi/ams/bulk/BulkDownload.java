package net.mayuzumi.ams.bulk;

import net.mayuzumi.ams.attribute.AttributeTarget;
import net.mayuzumi.ams.csvjob.CsvKind;
import net.mayuzumi.ams.tenant.Role;
import net.mayuzumi.ams.web.RememberedConditions;

/**
 * 出席の一括ダウンロードの種類（【講義ごと】【学生ごと】。2026-12-14 に 2 つのコントローラーから、時限出席リストの {@code RateList} と同じ形にまとめた）。
 *
 * <p>2 つの違いは、この enum の値だけ：URL、条件の属性の対象（講義・学生）、必ず選ぶ属性レベル（役割の列）、まとまり（講義・学生）の読み方、
 * ファイル名、画面の文言。画面（{@code bulk/download.html}）・コントローラー（{@link BulkDownloadController}）・
 * リポジトリーの入口（{@link BulkAttendanceRepository#countAlone}・{@link BulkAttendanceRepository#forEachAlone}）は 1 つずつ。
 * CSV の列は、どちらも一括アップロードと同じ 5 列。
 */
enum BulkDownload implements CsvKind {

    /** 【講義ごと】（{@code /bulk/attendances/download}）：条件に合う講義の出席。並びは講義コード・実施日・時限・学籍番号。 */
    LECTURES("/bulk/attendances/download", "出席の一括ダウンロード【講義ごと】", "出席の一括ダウンロード（講義ごと）",
            AttributeTarget.LECTURE, RememberedConditions.AttrGroup.LECTURE, "attendances-bulk", "ams-bulk-csv-",
            "講義コード・講義名",
            "条件に合う講義の、入力してある出席を、1 つの CSV ファイルで受け取ります。列は出席の一括アップロードと同じで、直してそのままアップロードできます。",
            "入るのは、担当している講義（出席を変更できる講義）だけです。", "講義", "件"),

    /** 【学生ごと】（{@code /bulk/attendances/download/students}。2026-12-07）：条件に合う学生の出席。並びは学籍番号・講義コード・実施日・時限。 */
    STUDENTS("/bulk/attendances/download/students", "出席の一括ダウンロード【学生ごと】", "出席の一括ダウンロード（学生ごと）",
            AttributeTarget.STUDENT, RememberedConditions.AttrGroup.STUDENT, "attendances-bulk-students",
            "ams-bulk-students-csv-", "学籍番号・氏名・フリガナ",
            "条件に合う学生の、入力してある出席を、1 つの CSV ファイルで受け取ります。行は学籍番号の順です。列は出席の一括アップロードと同じで、直してそのままアップロードできます。",
            "入るのは、担当している講義（出席を変更できる講義）の履修者の、その講義の出席だけです。", "学生", "人");

    private final String path;
    private final String title;
    private final String logName;
    private final AttributeTarget target;
    private final RememberedConditions.AttrGroup attrGroup;
    private final String filePrefix;
    private final String tempPrefix;
    private final String keywordPlaceholder;
    private final String intro;
    private final String ownOnlyNote;
    private final String groupName;
    private final String groupUnit;

    BulkDownload(String path, String title, String logName, AttributeTarget target,
            RememberedConditions.AttrGroup attrGroup, String filePrefix, String tempPrefix, String keywordPlaceholder,
            String intro, String ownOnlyNote, String groupName, String groupUnit) {
        this.path = path;
        this.title = title;
        this.logName = logName;
        this.target = target;
        this.attrGroup = attrGroup;
        this.filePrefix = filePrefix;
        this.tempPrefix = tempPrefix;
        this.keywordPlaceholder = keywordPlaceholder;
        this.intro = intro;
        this.ownOnlyNote = ownOnlyNote;
        this.groupName = groupName;
        this.groupUnit = groupUnit;
    }

    /**
     * 条件の画面の URL を返す（CSV は、これに {@code /csv} を付けたもの）。
     *
     * @return 例：{@code /bulk/attendances/download}
     */
    public String path() {
        return path;
    }

    /**
     * 画面の名前を返す（見出しとタブ。上部メニューのサブメニュー〈{@code fragments/layout}〉にも同じ名前を書いている）。
     *
     * @return 例：「出席の一括ダウンロード【講義ごと】」
     */
    public String title() {
        return title;
    }

    /**
     * ログに書く名前を返す（CSV の処理の種類として、{@link CsvKind}）。
     *
     * @return 例：「出席の一括ダウンロード（講義ごと）」
     */
    @Override
    public String logName() {
        return logName;
    }

    /**
     * 同時にする数の枠をいくつ使うかを返す（CSV を作る接続の 1 本だけ）。
     *
     * @return 1
     */
    @Override
    public int slots() {
        return 1;
    }

    /**
     * 条件の属性の対象を返す。
     *
     * @return 講義ごとは講義、学生ごとは学生
     */
    AttributeTarget target() {
        return target;
    }

    /**
     * 条件を覚える cookie の系統を返す（ファイル操作の cookie の中で、講義ごとと学生ごとを分けて覚える）。
     *
     * @return 講義ごとは講義の系統、学生ごとは学生の系統
     */
    RememberedConditions.AttrGroup attrGroup() {
        return attrGroup;
    }

    /**
     * 必ず選ぶ属性の範囲を返す（役割の「一括ダウンロード【講義ごと】／【学生ごと】の属性レベル」）。
     *
     * @param role ログインしている人の役割
     * @return {@code attr_no} が 1〜この値の属性を必ず選ぶ（0 は指定なし）
     */
    int requiredAttrLevel(Role role) {
        return switch (this) {
            case LECTURES -> role.requiredAttrLevelBulkDownload();
            case STUDENTS -> role.requiredAttrLevelBulkDownloadStudents();
        };
    }

    /**
     * CSV のファイル名を返す。
     *
     * @param downloadTime ダウンロードの日時（{@code yyyyMMdd-HHmmss}。DB の時刻）
     * @return 例：{@code attendances-bulk_20261214-101500.csv}
     */
    String fileName(String downloadTime) {
        return filePrefix + "_" + downloadTime + ".csv";
    }

    /**
     * 一時ファイルの名前の先頭を返す。
     *
     * @return 例：{@code ams-bulk-csv-}
     */
    String tempPrefix() {
        return tempPrefix;
    }

    /**
     * キーワードの欄の薄い字を返す。
     *
     * @return 例：「講義コード・講義名」
     */
    public String keywordPlaceholder() {
        return keywordPlaceholder;
    }

    /**
     * 画面の上の説明を返す。
     *
     * @return 説明の文
     */
    public String intro() {
        return intro;
    }

    /**
     * 担当の講義だけが入る人（権限レベル 5）に出す説明を返す。
     *
     * @return 説明の文
     */
    public String ownOnlyNote() {
        return ownOnlyNote;
    }

    /**
     * 件数の行のまとまりの部分を返す。
     *
     * @param groups まとまり（講義・学生）の数
     * @return 例：「講義 3 件」「学生 2 人」
     */
    public String groupCount(long groups) {
        return groupName + " " + groups + " " + groupUnit;
    }
}
