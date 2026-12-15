package net.mayuzumi.ams.lecture;

import org.springframework.boot.context.properties.ConfigurationProperties;

import net.mayuzumi.ams.web.SettingsException;

/**
 * 講義の詳細の画面で、一度に扱える数の上限（{@code application.yaml} の {@code ams.lectures}）。
 *
 * <p>1 回の処理の重さを抑えるための値。Cloud Run では環境変数（{@code AMS_LECTURES_STUDENTS_MAXADD} など）で上書きできる。
 *
 * @param students    履修者の追加
 * @param instructors 講義担当の追加と検索
 */
@ConfigurationProperties("ams.lectures")
public record LectureLimits(Students students, Instructors instructors) {

    /**
     * オブジェクトの生成（Spring が {@code application.yaml} から呼び出す、テストでは値を決めて呼ぶ）。
     *
     * @param students    履修者の追加の上限
     * @param instructors 講義担当の追加と検索の上限
     * @throws SettingsException 値がないか、0 以下のとき（設定の間違いで起動を止める）
     */
    public LectureLimits {
        SettingsException.positive("ams.lectures.students.max-add",
                SettingsException.required("ams.lectures.students", students).maxAdd());
        SettingsException.required("ams.lectures.instructors", instructors);
        SettingsException.positive("ams.lectures.instructors.max-add", instructors.maxAdd());
        SettingsException.positive("ams.lectures.instructors.max-search-results", instructors.maxSearchResults());
    }

    /**
     * 履修者の追加の上限（{@code ams.lectures.students}）。
     *
     * @param maxAdd 学籍番号のまとめて追加で、一度に入れられる数
     */
    public record Students(int maxAdd) {
    }

    /**
     * 講義担当の追加と検索の上限（{@code ams.lectures.instructors}）。
     *
     * @param maxAdd           ユーザー ID のまとめて追加で、一度に入れられる数
     * @param maxSearchResults 検索（{@code iq}）で、一度に出す候補の数
     */
    public record Instructors(int maxAdd, int maxSearchResults) {
    }
}
