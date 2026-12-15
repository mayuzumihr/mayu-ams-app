package net.mayuzumi.ams.lecture;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Permission;
import net.mayuzumi.ams.web.ForbiddenException;
import net.mayuzumi.ams.web.NotFoundException;

/**
 * 講義を見られるか・変えられるかの判定。
 *
 * <p>見られるのは、担当以外の講義を見られる立場（{@link Permission#ALL_LECTURES_VIEW}。権限レベル 1〜4）ならすべての講義、
 * そうでない立場（レベル 5・6）は担当の講義（{@code t_lecture_instructors}）だけ。
 * 見られない講義は、他のテナントの講義と同じく、存在しないものとして 404 にする。
 *
 * <p>変えられる（出席の入力、実施日・時限と履修者の追加・削除、出席の CSV）のは、担当以外の講義も変えられる立場
 * （{@link Permission#ALL_LECTURES_EDIT}。レベル 1〜3）ならすべての講義、担当の講義を変えられる立場
 * （{@link Permission#OWN_LECTURES_EDIT}。レベル 4・5）なら担当の講義だけ。見られるが変えられない講義は 403 にする。
 *
 * <p>出席データのダウンロードは、担当の講義を変えられる立場（{@link Permission#OWN_LECTURES_EDIT}。レベル 1〜5）なら、見られる講義でできる
 * （レベル 4 は担当以外の見るだけの講義も。レベル 6 は 403。出席の一括ダウンロードと同じ範囲。2026-12-04。利用者の指示。{@link #requireDownload}）。
 *
 * <p>講義担当の追加・削除は、役割の「講義担当者を操作できる」（{@link Permission#INSTRUCTORS_ASSIGN}）があれば、
 * 権限レベルに関係なく、見られる講義でできる（{@link #requireInstructorManage}）。見られない講義には、
 * 自分を講義担当に足して見られる講義を広げることができないよう、404 にする。
 */
@Component
public class LectureGuard {

    private final LectureRepository lectures;
    private final LectureInstructorRepository instructors;

    /**
     * 見られる講義と、変えられるかどうか。
     *
     * @param lecture  講義
     * @param editable     出席の入力、実施日・時限と履修者の追加・削除、出席の CSV のアップロードができれば {@code true}（できなければ見るだけ）
     * @param downloadable 出席データをダウンロードできれば {@code true}（{@link LectureGuard#requireDownload}）
     */
    public record LectureAccess(LectureRow lecture, boolean editable, boolean downloadable) {
    }

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param lectures    講義のリポジトリ
     * @param instructors 講義担当のリポジトリ
     */
    LectureGuard(LectureRepository lectures, LectureInstructorRepository instructors) {
        this.lectures = lectures;
        this.instructors = instructors;
    }

    /**
     * 見られる講義を返す（画面を出すとき）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（大文字・小文字は区別しない）
     * @return 講義と、変えられるかどうか
     * @throws NotFoundException 講義がないとき、見られない講義のとき
     */
    public LectureAccess requireView(CurrentUser user, String lectureCode) {
        LectureRow lecture = lectures.findByCode(user.tenant(), lectureCode).orElseThrow(NotFoundException::new);
        // 講義担当かどうかは、立場だけで決まらないときだけ読む。
        // 講義コードは URL の文字ではなく、DB から読んだコードで引く
        boolean viewAll = user.can(Permission.ALL_LECTURES_VIEW);
        boolean editAll = user.can(Permission.ALL_LECTURES_EDIT);
        boolean instructor = !editAll
                && instructors.isInstructor(user.tenant(), lecture.lectureCode(), user.userId());
        if (!viewAll && !instructor) {
            throw new NotFoundException();
        }
        return new LectureAccess(lecture, canEdit(user, instructor), user.can(Permission.OWN_LECTURES_EDIT));
    }

    /**
     * 見られる講義のうち、変えられるものを返す（学生の出席の一覧で、講義の行ごとに入力欄を出すか決める。2026-12-09）。
     *
     * <p>決まりは {@link #requireEdit} と同じ（1 か所で決める。{@link #canEdit}）。保存のときは、今までどおり講義ごとに {@link #requireEdit} で確かめる。
     *
     * @param user         ログインしている人
     * @param lectureCodes 講義コード（DB から読んだ、この人が見られる講義のもの）
     * @return 変えられる講義の講義コード（大文字にしたもの）
     */
    public Set<String> editableLectures(CurrentUser user, List<String> lectureCodes) {
        Set<String> taught = user.can(Permission.ALL_LECTURES_EDIT) || !user.can(Permission.OWN_LECTURES_EDIT)
                ? Set.of()
                : instructors.findTaughtAmong(user.tenant(), lectureCodes, user.userId());
        return lectureCodes.stream()
                .map(code -> code.toUpperCase(Locale.ROOT))
                .filter(code -> canEdit(user, taught.contains(code)))
                .collect(Collectors.toSet());
    }

    // 講義を変えられるか：担当以外の講義も変えられる立場か、講義担当で担当の講義を変えられる立場
    private static boolean canEdit(CurrentUser user, boolean instructor) {
        return user.can(Permission.ALL_LECTURES_EDIT) || (instructor && user.can(Permission.OWN_LECTURES_EDIT));
    }

    /**
     * 変えられる講義を返す（出席の保存、実施日・時限と履修者の追加・削除、出席の CSV）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（大文字・小文字は区別しない）
     * @return 講義
     * @throws NotFoundException  講義がないとき、見られない講義のとき
     * @throws ForbiddenException 見られるが、変えられない講義のとき
     */
    public LectureRow requireEdit(CurrentUser user, String lectureCode) {
        LectureAccess access = requireView(user, lectureCode);
        if (!access.editable()) {
            throw new ForbiddenException();
        }
        return access.lecture();
    }

    /**
     * 出席データをダウンロードできる講義を返す（出席データのダウンロード）。
     *
     * <p>見られる講義のうち、担当の講義を変えられる立場（レベル 1〜5）なら、見るだけの講義（レベル 4 の担当以外の講義）でもよい。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（大文字・小文字は区別しない）
     * @return 講義
     * @throws NotFoundException  講義がないとき、見られない講義のとき
     * @throws ForbiddenException 見られるが、ダウンロードできない立場（レベル 6）のとき
     */
    public LectureRow requireDownload(CurrentUser user, String lectureCode) {
        LectureAccess access = requireView(user, lectureCode);
        if (!access.downloadable()) {
            throw new ForbiddenException();
        }
        return access.lecture();
    }

    /**
     * 出席を変えられる講義を探す（ファイル操作の一括アップロード。講義ごとに確かめ、例外にしない）。
     *
     * <p>{@link #requireEdit} と同じ決まり。講義がない・見られない・見るだけの講義は、どれも空にする
     * （理由を分けると、担当していない講義があるかが分かってしまうため）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（大文字・小文字は区別しない）
     * @return 講義。変えられなければ空
     */
    public Optional<LectureRow> findEditable(CurrentUser user, String lectureCode) {
        try {
            return Optional.of(requireEdit(user, lectureCode));
        } catch (NotFoundException | ForbiddenException e) {
            return Optional.empty();
        }
    }

    /**
     * 講義担当を追加・削除できる講義を返す（講義担当の追加・削除）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（大文字・小文字は区別しない）
     * @return 講義
     * @throws ForbiddenException 役割に「講義担当者を操作できる」がないとき
     * @throws NotFoundException  講義がないとき、見られない講義のとき
     */
    LectureRow requireInstructorManage(CurrentUser user, String lectureCode) {
        user.require(Permission.INSTRUCTORS_ASSIGN);
        return requireView(user, lectureCode).lecture();
    }
}
