package net.mayuzumi.ams.attendance;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

import net.mayuzumi.ams.lecture.ConflictRetry;
import net.mayuzumi.ams.lecture.LecturePeriodRepository;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;
import net.mayuzumi.ams.tenant.UnrecordedStatusDirectory;

/**
 * 出席（{@code t_attendances}、学生 × 時限ごとに 1 行）の読み書き。
 *
 * <p>出席の行は、時限・履修者を追加したときに未入力の区分で作る。取り込んだ時限など、出席の行がない学生は未入力として数える。
 * 保存は、時限ごとの画面・出席の一覧・CSV ファイルで同じ考え方（{@link #saveGrid}）で、このテナントの出席区分だけを受け付ける。
 * 同時に書き込まれて DB が「やり直して」と返したら、やり直す（{@link ConflictRetry}）。
 */
@Repository
class AttendanceRepository {

    /**
     * 時限ごとの出席の入力の 1 行。
     *
     * @param studentCode 学籍番号
     * @param studentName 氏名
     * @param statusCode  今の出席区分コード（出席の行がなければ未入力の区分）
     */
    record AttendanceItem(String studentCode, String studentName, String statusCode) {
    }

    /**
     * 出席区分の選択肢。
     *
     * @param statusCode       出席区分コード
     * @param statusName       名前
     * @param countsAsAttended 出席として数える（出席率の分子に入れる）
     * @param countsAsRequired 出席すべき時限に数える（出席率の分母に入れる）
     * @param displayColor     画面で区分に付ける色（{@code #RRGGBB}。色を付けないときは {@code null}）
     */
    record StatusItem(String statusCode, String statusName, boolean countsAsAttended, boolean countsAsRequired,
            String displayColor) {
    }

    /**
     * 出席の一覧の 1 マス（学生 × 時限）。
     *
     * @param studentCode 学籍番号
     * @param lectureDate 実施日
     * @param periodNo    時限
     * @param statusCode  出席区分コード
     */
    record GridCell(String studentCode, LocalDate lectureDate, int periodNo, String statusCode) {
    }

    /**
     * 出席の CSV ファイルの登録の結果。
     *
     * @param addedPeriods 追加した実施日・時限の数
     * @param changed      変わった出席の数
     */
    record UploadResult(int addedPeriods, int changed) {
    }

    private final TenantJdbc db;
    private final ConflictRetry retry;
    private final LecturePeriodRepository periods;
    private final UnrecordedStatusDirectory unrecorded;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db      DB の入口
     * @param retry   同時に書き込まれたときにやり直す部品
     * @param periods 実施日・時限のリポジトリ（CSV ファイルの登録で時限を足す）
     * @param unrecorded テナントの未入力の出席区分コード（行がないマスを未入力にするときは行を作らない）
     */
    AttendanceRepository(TenantJdbc db, ConflictRetry retry, LecturePeriodRepository periods,
            UnrecordedStatusDirectory unrecorded) {
        this.db = db;
        this.retry = retry;
        this.periods = periods;
        this.unrecorded = unrecorded;
    }

    /**
     * テナントの未入力の出席区分コードを読む（出席の行がないマスに出す区分）。
     *
     * @param tenant ログインしている人のテナント
     * @return 未入力の出席区分コード
     */
    String unrecordedCode(TenantContext tenant) {
        return unrecorded.code(tenant);
    }

    /**
     * 未入力の区分が出席区分に登録されていなければ、未入力の行を作る操作を止める理由の文を返す
     * （{@link UnrecordedStatusDirectory#missingError}）。
     *
     * @param tenant  ログインしている人のテナント
     * @param notDone 止めた操作（「。」は付けない）
     * @return 登録されていなければ理由の文。登録されていれば空
     */
    Optional<String> unrecordedMissingError(TenantContext tenant, String notDone) {
        return unrecorded.missingError(tenant, notDone);
    }

    /**
     * 出席区分の選択肢を読む。
     *
     * @param tenant ログインしている人のテナント
     * @return 出席区分（表示順）
     */
    List<StatusItem> findStatuses(TenantContext tenant) {
        return db.sql(tenant, """
                SELECT status_code, status_name, counts_as_attended, counts_as_required, display_color
                  FROM t_attendance_statuses
                 WHERE tenant_code = :tenant
                 ORDER BY display_order, status_code
                """)
                .query(StatusItem.class)
                .list();
    }

    /**
     * ある時限の出席を読む（時限ごとの出席の画面）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @param lectureDate 実施日
     * @param periodNo    時限
     * @return 履修者全員の出席（学籍番号の順）。出席の行がない学生は未入力の区分
     */
    List<AttendanceItem> findSheet(TenantContext tenant, String lectureCode, LocalDate lectureDate, int periodNo) {
        return db.sql(tenant, """
                SELECT e.student_code, CONCAT_WS(' ', s.family_name, s.given_name) AS student_name,
                       COALESCE(a.status_code, tn.unrecorded_status_code) AS status_code
                  FROM t_enrollments e
                  JOIN t_students s ON s.tenant_code = e.tenant_code AND s.student_code = e.student_code
                  JOIN t_tenants tn ON tn.tenant_code = e.tenant_code
                  LEFT JOIN t_attendances a
                    ON a.tenant_code = e.tenant_code AND a.lecture_code = e.lecture_code
                   AND a.student_code = e.student_code
                   AND a.lecture_date = :lectureDate AND a.period_no = :periodNo
                 WHERE e.tenant_code = :tenant AND e.lecture_code = :lectureCode
                 ORDER BY e.student_code
                """)
                .param("lectureCode", lectureCode)
                .param("lectureDate", lectureDate)
                .param("periodNo", periodNo)
                .query(AttendanceItem.class)
                .list();
    }

    /**
     * 講義のすべての出席の行を読む（出席データのダウンロードに使う）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @return 出席の行（未入力の区分の行も。実施日・時限・学籍番号の順）
     */
    List<GridCell> findRecords(TenantContext tenant, String lectureCode) {
        return db.sql(tenant, """
                SELECT student_code, lecture_date, period_no, status_code
                  FROM t_attendances
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                 ORDER BY lecture_date, period_no, student_code
                """)
                .param("lectureCode", lectureCode)
                .query(GridCell.class)
                .list();
    }

    /**
     * 講義の、ある期間の出席を読む（出席の一覧の、1 か月分の表のマスに出す）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @param from        期間の最初の日（この日を含む）
     * @param to          期間の最後の日（この日を含む）
     * @return 出席の行
     */
    List<GridCell> findByLectureBetween(TenantContext tenant, String lectureCode, LocalDate from, LocalDate to) {
        return db.sql(tenant, """
                SELECT student_code, lecture_date, period_no, status_code
                  FROM t_attendances
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                   AND lecture_date BETWEEN :from AND :to
                """)
                .param("lectureCode", lectureCode)
                .param("from", from)
                .param("to", to)
                .query(GridCell.class)
                .list();
    }

    /**
     * 講義のすべての出席を読む（出席の CSV ファイル）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @return 出席の行
     */
    List<GridCell> findByLecture(TenantContext tenant, String lectureCode) {
        return db.sql(tenant, """
                SELECT student_code, lecture_date, period_no, status_code
                  FROM t_attendances
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                """)
                .param("lectureCode", lectureCode)
                .query(GridCell.class)
                .list();
    }

    /**
     * 一覧の画面で入力した出席を保存する。
     *
     * <p>このテナントの出席区分だけを受け付ける。出席の行があれば更新し、なければ、
     * 履修者でその講義の時限があるときだけ作る（未入力の区分のままなら作らない）。
     * 同時に同じマスを保存されて DB が「やり直して」と返したら、やり直す（{@link ConflictRetry}。あとの保存の値になる）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @param cells       保存するマス
     * @return 変わった件数
     */
    int saveGrid(TenantContext tenant, String lectureCode, List<GridCell> cells) {
        return retry.inTransaction(() -> saveGridOnce(tenant, lectureCode, cells).changed());
    }

    /**
     * いくつかの講義の出席を、まとめて保存する（学生の出席の一覧。{@link StudentAttendanceGridController}。2026-12-08）。
     *
     * <p>講義ごとの保存は {@link #saveGrid} と同じ。すべての講義を 1 つのトランザクションで保存し、
     * DB が「やり直して」と返したら、すべてをやり直す（{@link ConflictRetry}）。
     *
     * @param tenant         ログインしている人のテナント
     * @param cellsByLecture 講義コード（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）→ 保存するマス
     * @return 変わった件数
     */
    int saveLectures(TenantContext tenant, Map<String, List<GridCell>> cellsByLecture) {
        return retry.inTransaction(() -> {
            int changed = 0;
            for (Map.Entry<String, List<GridCell>> e : cellsByLecture.entrySet()) {
                changed += saveGridOnce(tenant, e.getKey(), e.getValue()).changed();
            }
            return changed;
        });
    }

    /**
     * 出席の CSV ファイルの登録。講義にない実施日・時限を追加してから（履修者全員の出席を未入力で作る）、出席を保存する。
     *
     * <p>出席の保存は {@link #saveGrid} と同じ。1 つのトランザクションで行い、DB が「やり直して」と返したら、やり直す（{@link ConflictRetry}）。
     * チェックのあとでほかの人が同じ時限を追加していれば、その時限は追加せずに出席だけを保存する。
     * チェックのあとで出席区分・履修者・時限が消されて、保存できない出席が 1 件でもあれば、例外にして 1 件も保存しない
     * （黙って飛ばすと、画面に出す保存の件数がファイルの行の数と合わなくなるため）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @param newPeriods  講義にない（追加する）実施日・時限
     * @param cells       保存する出席
     * @return 登録の結果
     * @throws org.springframework.dao.DataIntegrityViolationException 保存できない出席があったとき（1 件も保存しない）
     */
    UploadResult saveWithPeriods(TenantContext tenant, String lectureCode, List<LecturePeriodRepository.PeriodKey> newPeriods,
            List<GridCell> cells) {
        return retry.inTransaction(() -> saveWithPeriodsInCurrentTransaction(tenant, lectureCode, newPeriods, cells));
    }

    /**
     * {@link #saveWithPeriods} と同じ登録を、今のトランザクションの中で行う（やり直しは呼ぶ側の {@link ConflictRetry} が行う）。
     *
     * <p>ファイル操作の一括アップロードは、講義ごとに、もう一度のチェックと登録を 1 つのトランザクションで行うので、これを使う。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @param newPeriods  講義にない（追加する）実施日・時限
     * @param cells       保存する出席
     * @return 登録の結果
     * @throws org.springframework.dao.DataIntegrityViolationException 保存できない出席があったとき（トランザクションごと取り消す）
     */
    UploadResult saveWithPeriodsInCurrentTransaction(TenantContext tenant, String lectureCode,
            List<LecturePeriodRepository.PeriodKey> newPeriods, List<GridCell> cells) {
        int added = periods.addMissingInCurrentTransaction(tenant, lectureCode, newPeriods);
        Saved saved = saveGridOnce(tenant, lectureCode, cells);
        if (saved.skipped() > 0) {
            // トランザクションごと取り消す（やり直しはしない。呼ぶ側が「もう一度アップロードしてください」と出す）
            throw new DataIntegrityViolationException("保存できない出席がある：" + saved.skipped() + " 件");
        }
        return new UploadResult(added, saved.changed());
    }

    /**
     * 出席の保存と時限のコピーの結果。
     *
     * @param saved   画面の出席の保存で変わった件数
     * @param copied  コピーした時限（小さい順）
     * @param missing 講義にないため、コピーしなかった時限（小さい順）
     * @param changed コピーで変わった出席の件数
     */
    record CopyResult(int saved, List<Integer> copied, List<Integer> missing, int changed) {
    }

    /**
     * 画面の出席を保存してから、時限の出席を同じ日のほかの時限にコピーする（コピーして保存）。
     *
     * <p>使うのは時限ごとの出席の画面だけ（{@link AttendanceCopy}）。出席の一覧の時限のコピーは画面の選択を変えるだけで、保存は {@link #saveGrid}。
     *
     * <p>まず {@code cells}（画面の出席）を {@link #saveGrid} と同じしかたで保存し（保存できないマスは、{@link #saveGrid} と同じく飛ばす）、
     * そのあとのコピー元の出席を、履修者全員の分（行のない学生は未入力）コピーする。コピー先の出席は、コピー元と同じになるように上書きする
     * （コピー元が未入力なら、コピー先も未入力に戻す）。コピーで書き込むのはコピー元の {@code lectureDate} の時限だけで、コピー先は時限の番号だけで受け取るので、
     * コピーでほかの日付の出席は変わらない（{@code cells} に入っているマスは、画面で変えたものとして保存する）。
     * コピー元と同じ時限は飛ばし、講義にない時限は {@code missing} に入れて何もしない。
     * 保存からコピーまでを 1 つのトランザクションで行い、DB が「やり直して」と返したら、やり直す（{@link ConflictRetry}）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @param cells       先に保存する画面の出席（時限ごとの画面の、コピー元の時限の出席。空でもよい）
     * @param lectureDate 実施日（コピー元とコピー先で同じ）
     * @param sourceNo    コピー元の時限（講義にあることを確かめたもの）
     * @param targetNos   コピー先の時限
     * @return 保存とコピーの結果
     * @throws org.springframework.dao.DataIntegrityViolationException 出席区分・履修者が消されてコピーできない出席があったとき（保存もしない）
     */
    CopyResult saveAndCopy(TenantContext tenant, String lectureCode, List<GridCell> cells, LocalDate lectureDate,
            int sourceNo, Collection<Integer> targetNos) {
        List<Integer> targets = targetNos.stream()
                .filter(no -> no != sourceNo)
                .distinct()
                .sorted()
                .toList();
        return retry.inTransaction(() -> {
            int saved = saveGridOnce(tenant, lectureCode, cells).changed();
            List<Integer> copied = new ArrayList<>();
            List<Integer> missing = new ArrayList<>();
            for (int no : targets) {
                (periods.exists(tenant, lectureCode, lectureDate, no) ? copied : missing).add(no);
            }
            List<AttendanceItem> source = findSheet(tenant, lectureCode, lectureDate, sourceNo);
            List<GridCell> copies = new ArrayList<>();
            for (int no : copied) {
                for (AttendanceItem item : source) {
                    copies.add(new GridCell(item.studentCode(), lectureDate, no, item.statusCode()));
                }
            }
            Saved result = saveGridOnce(tenant, lectureCode, copies);
            if (result.skipped() > 0) {
                throw new DataIntegrityViolationException("コピーできない出席がある：" + result.skipped() + " 件");
            }
            return new CopyResult(saved, copied, missing, result.changed());
        });
    }

    // 保存の結果：変わった件数と、出席区分・履修者・時限がないため保存できなかった件数
    private record Saved(int changed, int skipped) {
    }

    private Saved saveGridOnce(TenantContext tenant, String lectureCode, List<GridCell> cells) {
        Set<String> statuses = findStatuses(tenant).stream()
                .map(StatusItem::statusCode)
                .collect(Collectors.toSet());
        String unrecordedCode = unrecorded.code(tenant);
        int changed = 0;
        int skipped = 0;
        for (GridCell cell : cells) {
            if (!statuses.contains(cell.statusCode())) {
                skipped++;
                continue;
            }
            boolean exists = db.sql(tenant, """
                    SELECT COUNT(*)
                      FROM t_attendances
                     WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                       AND lecture_date = :lectureDate AND period_no = :periodNo AND student_code = :studentCode
                    """)
                    .param("lectureCode", lectureCode)
                    .param("lectureDate", cell.lectureDate())
                    .param("periodNo", cell.periodNo())
                    .param("studentCode", cell.studentCode())
                    .query(Integer.class)
                    .single() > 0;
            if (exists) {
                changed += db.sql(tenant, """
                        UPDATE t_attendances SET status_code = :statusCode
                         WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                           AND lecture_date = :lectureDate AND period_no = :periodNo
                           AND student_code = :studentCode AND status_code <> :statusCode
                        """)
                        .param("statusCode", cell.statusCode())
                        .param("lectureCode", lectureCode)
                        .param("lectureDate", cell.lectureDate())
                        .param("periodNo", cell.periodNo())
                        .param("studentCode", cell.studentCode())
                        .update();
            } else if (!unrecordedCode.equalsIgnoreCase(cell.statusCode())) {
                // 履修と時限を結んで作るので、履修者でない学生や、ない時限の行はできない（0 件なら保存できなかった）
                int inserted = db.sql(tenant, """
                        INSERT INTO t_attendances
                          (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code)
                        SELECT p.tenant_code, p.lecture_code, p.lecture_date, p.period_no, e.student_code, :statusCode
                          FROM t_lecture_periods p
                          JOIN t_enrollments e ON e.tenant_code = p.tenant_code AND e.lecture_code = p.lecture_code
                         WHERE p.tenant_code = :tenant AND p.lecture_code = :lectureCode
                           AND p.lecture_date = :lectureDate AND p.period_no = :periodNo
                           AND e.student_code = :studentCode
                        """)
                        .param("statusCode", cell.statusCode())
                        .param("lectureCode", lectureCode)
                        .param("lectureDate", cell.lectureDate())
                        .param("periodNo", cell.periodNo())
                        .param("studentCode", cell.studentCode())
                        .update();
                changed += inserted;
                if (inserted == 0) {
                    skipped++;
                }
            }
        }
        return new Saved(changed, skipped);
    }
}
