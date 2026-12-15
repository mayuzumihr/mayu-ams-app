package net.mayuzumi.ams.attendance;

import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import net.mayuzumi.ams.lecture.ConflictRetry;
import net.mayuzumi.ams.lecture.LectureGuard;
import net.mayuzumi.ams.lecture.LectureRow;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.web.CsvUpload;

/**
 * 講義をまたぐ出席の CSV のアップロードで、1 つの講義の行をチェック・登録する（{@link AttendanceFileUpload} が講義ごとに呼ぶ）。
 *
 * <p>講義ごとの出席の CSV（{@link AttendanceCsvController}）と同じ決まりで、行のチェックは {@link AttendanceCsv#checkRowsWithoutPreview}、
 * 登録は {@link AttendanceRepository#saveWithPeriodsInCurrentTransaction}。その講義の行に 1 つでもエラーがあれば、その講義は 1 件も登録しない。
 *
 * <p>出席を変えられない講義（ない・見られない・見るだけ）は、理由を分けずに 1 つの文にする（{@link #NOT_EDITABLE}。
 * 担当していない講義があるかを知らせないため）。
 */
@Component
class LectureAttendanceUpload {

    private static final Logger log = LoggerFactory.getLogger(LectureAttendanceUpload.class);


    /** 出席を変えられない講義の行に出す文（{@code %s} は書かれた講義コード）。 */
    static final String NOT_EDITABLE = "講義コード「%s」の講義は、見つからないか、出席を変更できません。";

    /** チェックのあとで DB が変わって登録できなかった講義の文。 */
    static final String CHANGED = "確かめたあとで講義・履修者・出席区分などが変わったため、この講義は登録できませんでした。もう一度アップロードしてください。";

    /** DB のエラー（接続を待ちきれないなど）で登録できなかった講義の文。 */
    static final String DB_ERROR = "DB のエラーのため、この講義は登録できませんでした。しばらく待ってから、この講義の行をもう一度アップロードしてください。";

    /**
     * 1 つの講義のチェックの結果。
     *
     * @param lectureCode 講義コード（変えられる講義なら登録されている形、そうでなければ書かれたまま）
     * @param lectureName 講義名（変えられない講義なら {@code null}）
     * @param errors      エラー（「N 行目：…」の形。変えられない講義は、講義の文だけ）。空ならエラーなし
     * @param rows        登録する行の数（エラーがあれば 0）
     * @param newPeriods  追加する実施日・時限の数（エラーがあれば 0）
     */
    record LectureCheck(String lectureCode, String lectureName, List<String> errors, int rows, int newPeriods) {

        /**
         * 講義が変えられないために、講義全体がエラーか。
         *
         * @return 変えられない講義なら {@code true}（このときは、どの行にも同じ理由を書く）
         */
        public boolean notEditable() {
            return lectureName == null;
        }
    }

    /**
     * 1 つの講義の登録の結果。
     *
     * @param check   登録の前のチェックの結果（エラーがあれば登録していない）
     * @param saved   登録したら {@code true}
     * @param added   追加した実施日・時限の数
     * @param changed 変わった出席の数
     * @param failure 登録できなかった理由（チェックのあとで DB が変わったとき。なければ {@code null}）
     */
    record LectureSave(LectureCheck check, boolean saved, int added, int changed, String failure) {
    }

    private final LectureGuard guard;
    private final AttendanceCsv csv;
    private final AttendanceRepository attendances;
    private final ConflictRetry retry;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param guard       講義を変えられるかを確かめる部品
     * @param csv         出席の CSV のチェック
     * @param attendances 出席のリポジトリ
     * @param retry       講義ごとのトランザクションとやり直し
     */
    LectureAttendanceUpload(LectureGuard guard, AttendanceCsv csv, AttendanceRepository attendances, ConflictRetry retry) {
        this.guard = guard;
        this.csv = csv;
        this.attendances = attendances;
        this.retry = retry;
    }

    /**
     * 1 つの講義の行をチェックする（DB は読むだけ）。
     *
     * @param user        ログインしている人
     * @param lectureCode ファイルに書かれた講義コード（全角を半角にし、前後の空白を除いたもの）
     * @param rows        その講義の行（並び順はファイルのまま）
     * @param addPeriods  講義にない実施日・時限を追加するか（学生の詳細からは {@code false}。そのときは、その行をエラーにする）
     * @return チェックの結果
     */
    LectureCheck check(CurrentUser user, String lectureCode, List<CsvUpload.Row> rows, boolean addPeriods) {
        Optional<LectureRow> lecture = guard.findEditable(user, lectureCode);
        if (lecture.isEmpty()) {
            return new LectureCheck(lectureCode, null, List.of(NOT_EDITABLE.formatted(lectureCode)), 0, 0);
        }
        return toCheck(lecture.get(), csv.checkRowsWithoutPreview(user.tenant(), lecture.get(), rows, addPeriods));
    }

    /**
     * 1 つの講義の行を、もう一度チェックしてから登録する（チェックと登録を 1 つの新しいトランザクションで行い、
     * DB が「やり直して」と返したら、やり直す。{@link ConflictRetry}）。
     *
     * <p>エラーがあれば登録しない。チェックのあとで DB が変わって登録できなければ、トランザクションごと取り消し、{@link #CHANGED} を返す。
     * ほかの DB のエラー（接続を待ちきれないなど）も、この講義だけを取り消して {@link #DB_ERROR} を返し、ログ（ERROR）に残す
     * （例外にすると、前の講義はもう登録してあるのにエラー画面になり、どの講義を登録したかが分からなくなるため。2026-12-04）。
     *
     * @param user        ログインしている人
     * @param lectureCode ファイルに書かれた講義コード
     * @param rows        その講義の行
     * @param addPeriods  講義にない実施日・時限を追加するか（学生の詳細からは {@code false}）
     * @return 登録の結果
     */
    LectureSave save(CurrentUser user, String lectureCode, List<CsvUpload.Row> rows, boolean addPeriods) {
        try {
            return retry.inTransaction(() -> {
                Optional<LectureRow> lecture = guard.findEditable(user, lectureCode);
                if (lecture.isEmpty()) {
                    return new LectureSave(new LectureCheck(lectureCode, null,
                            List.of(NOT_EDITABLE.formatted(lectureCode)), 0, 0), false, 0, 0, null);
                }
                AttendanceCsv.Result result = csv.checkRowsWithoutPreview(user.tenant(), lecture.get(), rows,
                        addPeriods);
                LectureCheck check = toCheck(lecture.get(), result);
                if (!check.errors().isEmpty()) {
                    return new LectureSave(check, false, 0, 0, null);
                }
                AttendanceRepository.UploadResult saved = attendances.saveWithPeriodsInCurrentTransaction(
                        user.tenant(), lecture.get().lectureCode(), result.newPeriods(),
                        result.checked().rows().stream().map(AttendanceCsv.Entry::cell).toList());
                return new LectureSave(check, true, saved.addedPeriods(), saved.changed(), null);
            });
        } catch (DataIntegrityViolationException | ConcurrencyFailureException e) {
            return new LectureSave(new LectureCheck(lectureCode, null, List.of(), 0, 0), false, 0, 0, CHANGED);
        } catch (DataAccessException e) {
            log.error("出席の一括アップロードで、講義を 1 つ登録できませんでした", e);
            return new LectureSave(new LectureCheck(lectureCode, null, List.of(), 0, 0), false, 0, 0, DB_ERROR);
        }
    }

    private static LectureCheck toCheck(LectureRow lecture, AttendanceCsv.Result result) {
        List<String> errors = result.checked().errors();
        return new LectureCheck(lecture.lectureCode(), lecture.lectureName(), errors,
                errors.isEmpty() ? result.checked().rows().size() : 0, errors.isEmpty() ? result.newPeriods().size() : 0);
    }
}
