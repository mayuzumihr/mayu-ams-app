package net.mayuzumi.ams.student;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import net.mayuzumi.ams.tenant.TenantContext;

/**
 * 見られる学生と、学生が履修している講義の出席の集計を読む入口（学生の詳細・学生の出席の一覧・学生の詳細からの出席の CSV で共通。2026-12-09）。
 *
 * <p>「どの学生を見られるか」と「講義ごとの出席率の数え方」を 1 か所にするためのもの。
 * 学生の詳細（{@link StudentController}）と、{@code attendance} パッケージの学生の出席の一覧・CSV は、どれもここを通して読む。
 */
@Component
public class StudentDirectory {

    private final StudentRepository students;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param students 学生のリポジトリ
     */
    StudentDirectory(StudentRepository students) {
        this.students = students;
    }

    /**
     * 見られる学生を読む。
     *
     * <p>すべての学生を見られる立場ならテナントのすべての学生、そうでなければ担当の講義の履修者だけ。
     *
     * @param tenant       ログインしている人のテナント
     * @param studentCode  学籍番号（大文字・小文字は区別しない）
     * @param viewerUserId 担当の講義の履修者だけを見られる人のユーザー ID（すべての学生を見られるなら {@code null}）
     * @return 学生（学籍番号は登録されている形）。いない・見られなければ空
     */
    public Optional<StudentRow> findVisible(TenantContext tenant, String studentCode, String viewerUserId) {
        if (!students.isVisible(tenant, studentCode, viewerUserId)) {
            return Optional.empty();
        }
        return students.findByCode(tenant, studentCode);
    }

    /**
     * 学生が履修している講義と、講義の属性と、講義全体の出席の集計を読む（講義コードの順）。
     *
     * <p>出席の行がない時限は未入力の区分として数える。学生の詳細の「履修している講義」と学生の出席の一覧の「出席率（全体）」で同じ値になる。
     *
     * @param tenant       ログインしている人のテナント
     * @param studentCode  学籍番号（{@link #findVisible} で読んだもの）
     * @param viewerUserId 担当の講義だけを見られる人のユーザー ID（すべての講義を見られるなら {@code null}）
     * @return 講義と出席の集計
     */
    public List<StudentLecture> findLectures(TenantContext tenant, String studentCode, String viewerUserId) {
        return students.findLectures(tenant, studentCode, viewerUserId);
    }
}
