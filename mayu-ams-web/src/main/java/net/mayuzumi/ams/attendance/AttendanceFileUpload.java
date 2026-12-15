package net.mayuzumi.ams.attendance;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import net.mayuzumi.ams.csvjob.CsvAdmission;
import net.mayuzumi.ams.csvjob.CsvLimiter;
import net.mayuzumi.ams.csvjob.CsvUserLock;
import net.mayuzumi.ams.attendance.LectureAttendanceUpload;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.web.Csv;
import net.mayuzumi.ams.web.CsvUpload;
import net.mayuzumi.ams.web.CsvUploadLimits;

/**
 * 出席の一括アップロード：1 つのファイルの行を講義ごとにまとめ、講義ごとにチェック・登録する。
 *
 * <p>決まり（2026-12-02 に利用者と決めた）：
 * <ul>
 *   <li>行は並び順を問わず、全部読んでから、講義コード（全角を半角にし、前後の空白を除き、大文字・小文字を区別しない）でまとめる。
 *       講義は、ファイルに最初に出てきた順に処理する</li>
 *   <li>講義の単位で止める：その講義の行に 1 つでもエラーがあれば、その講義は 1 件も登録しない。ほかの講義は登録する。
 *       登録は講義ごとに 1 つのトランザクション（{@link LectureAttendanceUpload#save}）</li>
 *   <li>同じ人は同時に 1 つ（{@link CsvUserLock}）・同時にする数の枠（{@link CsvLimiter}）は、出席率リストの CSV と共通。
 *       「次へ」と「登録」のリクエストのあいだだけ持つ</li>
 *   <li>時間の上限：講義と講義のあいだで時刻を見て、制限時間に間に合わなければやめる（{@link CsvAdmission.Permit#chunkDone}。
 *       出席率リストと同じ考え方）。登録でやめたら、登録し終えた講義は登録済み、残りは未処理</li>
 *   <li>1 行目の見出しは、テンプレートと同じか、その後ろに「エラーの理由」の列があるもの（エラーの行の CSV をそのまま直して出し直せる）</li>
 *   <li>学生の詳細から使うとき（{@link StudentAttendanceCsvController}。2026-12-08。画面の流れは {@link AttendanceFileUploadFlow}）は、学籍番号をその学生に限る（{@code onlyStudent}）。
 *       ほかの学籍番号の行がある講義は、エラーにして登録しない（講義の単位で止める決まりと同じ）。
 *       講義にない実施日・時限も追加せず、その行をエラーにする（追加すると、ほかの履修者全員の出席の行も作るため）</li>
 * </ul>
 *
 * <p>同じ人のロックは DB の接続ごとに効くので、読み取りだけのトランザクションでロックを取って処理のあいだ持ち、
 * 講義ごとの登録は、それとは別の新しいトランザクションで行う。
 */
@Component
class AttendanceFileUpload {

    private static final Logger log = LoggerFactory.getLogger(AttendanceFileUpload.class);

    /** エラーの行の CSV の最後の列（アップロードでは読み飛ばす）。 */
    static final String REASON = "エラーの理由";

    /** 学生の詳細から使うときに、ほかの学籍番号の行のエラー（%s はその学生の学籍番号）。 */
    static final String OTHER_STUDENT = "学籍番号は、この学生の %s だけを書いてください。";

    /** 時間がかかりすぎて登録しなかった講義の理由。 */
    static final String UNPROCESSED = "未処理（時間がかかりすぎたため）";

    /**
     * 講義の結果の状態。
     */
    enum Status {
        /** 確かめた結果、登録できる。 */
        READY,
        /** エラーがあるので登録しない。 */
        ERROR,
        /** 登録した。 */
        SAVED,
        /** 確かめたあとで DB が変わったため、登録できなかった。 */
        FAILED,
        /** 時間がかかりすぎたため、処理していない。 */
        UNPROCESSED
    }

    /**
     * 1 つの講義の結果。
     *
     * @param lectureCode 講義コード（変えられる講義なら登録されている形、そうでなければ書かれたまま）
     * @param lectureName 講義名（変えられない講義・講義コードのない行は {@code null}）
     * @param status      状態
     * @param messages    エラー・理由（「N 行目：…」の形、または講義全体の文）
     * @param lectureWide {@code messages} が講義全体の理由か（どの行にも同じ理由を書く）
     * @param rows        その講義の行（ファイルの順）
     * @param newPeriods  追加する（した）実施日・時限の数
     * @param changed     変わった出席の数（登録したときだけ）
     */
    record LectureResult(String lectureCode, String lectureName, Status status, List<String> messages,
            boolean lectureWide, List<CsvUpload.Row> rows, int newPeriods, int changed) {

        /**
         * 登録しなかった講義か（エラーの行の CSV に入れる）。
         *
         * @return エラー・登録できなかった・未処理なら {@code true}
         */
        boolean notSaved() {
            return status == Status.ERROR || status == Status.FAILED || status == Status.UNPROCESSED;
        }
    }

    /**
     * 始められなかった理由。
     */
    enum Refusal {
        /** 同じ人のほかの処理が動いている。 */
        USER_BUSY,
        /** 同時にする数の枠がいっぱい。 */
        BUSY
    }

    /**
     * 確かめ・登録の結果。
     *
     * @param refusal    始められなかった理由（始めたら {@code null}）
     * @param fileErrors ファイル全体のエラー（見出し・行の数・文字コードなど。あれば講義ごとの処理はしない）
     * @param lectures   講義ごとの結果（ファイルに出てきた順）
     * @param stopped    時間がかかりすぎて途中でやめたら {@code true}
     */
    record Outcome(Refusal refusal, List<String> fileErrors, List<LectureResult> lectures, boolean stopped) {

        /**
         * 登録できる（した）講義の数を数える。
         *
         * @param status 数える状態
         * @return その状態の講義の数
         */
        long count(Status status) {
            return lectures.stream().filter(l -> l.status() == status).count();
        }
    }

    private final LectureAttendanceUpload lectures;
    private final CsvUserLock lock;
    private final CsvLimiter limiter;
    private final TransactionTemplate lockTransaction;
    private final CsvUploadLimits limits;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param lectures           講義ごとのチェック・登録
     * @param lock               同じ人の処理を同時に 1 つにするロック（出席率リストの CSV と共通）
     * @param limiter            同時にする数の枠（出席率リストの CSV と共通）
     * @param transactionManager ロックを持つ読み取りだけのトランザクション
     * @param limits             アップロードの上限（行の数）
     */
    AttendanceFileUpload(LectureAttendanceUpload lectures, CsvUserLock lock, CsvLimiter limiter,
            PlatformTransactionManager transactionManager, CsvUploadLimits limits) {
        this.lectures = lectures;
        this.lock = lock;
        this.limiter = limiter;
        this.lockTransaction = new TransactionTemplate(transactionManager);
        this.lockTransaction.setReadOnly(true);
        this.limits = limits;
    }

    /**
     * ファイルを確かめる（「次へ」。DB は読むだけ）。
     *
     * @param user        ログインしている人
     * @param text        ファイルの文字
     * @param onlyStudent 学籍番号をこの学生（登録されている形）に限る。限らないなら {@code null}
     * @return 講義ごとの確かめの結果
     */
    Outcome check(CurrentUser user, String text, String onlyStudent) {
        return run(user, text, AttendanceUploadKind.ATTENDANCE_UPLOAD_CHECK, onlyStudent, (code, rows) -> {
            LectureAttendanceUpload.LectureCheck check = lectures.check(user, code, rows, onlyStudent == null);
            return fromCheck(check, rows, check.errors().isEmpty() ? Status.READY : Status.ERROR);
        });
    }

    /**
     * ファイルを、講義ごとにもう一度確かめてから登録する（「登録」）。エラーのない講義だけを登録する。
     *
     * @param user        ログインしている人
     * @param text        ファイルの文字（確かめの画面の hidden の欄）
     * @param onlyStudent 学籍番号をこの学生（登録されている形）に限る。限らないなら {@code null}
     * @return 講義ごとの登録の結果
     */
    Outcome register(CurrentUser user, String text, String onlyStudent) {
        return run(user, text, AttendanceUploadKind.ATTENDANCE_UPLOAD_REGISTER, onlyStudent, (code, rows) -> {
            LectureAttendanceUpload.LectureSave save = lectures.save(user, code, rows, onlyStudent == null);
            if (save.failure() != null) {
                return new LectureResult(code, null, Status.FAILED, List.of(save.failure()), true, rows, 0, 0);
            }
            if (!save.saved()) {
                return fromCheck(save.check(), rows, Status.ERROR);
            }
            return new LectureResult(save.check().lectureCode(), save.check().lectureName(), Status.SAVED, List.of(),
                    false, rows, save.added(), save.changed());
        });
    }

    // ファイルを読み、ロックと枠を取って、講義ごとに work を呼ぶ（講義と講義のあいだで時間を見る）
    private Outcome run(CurrentUser user, String text, AttendanceUploadKind kind, String onlyStudent,
            BiFunction<String, List<CsvUpload.Row>, LectureResult> work) {
        CsvUpload.Read read = read(text);
        if (!read.errors().isEmpty()) {
            return new Outcome(null, read.errors(), List.of(), false);
        }
        Map<String, List<CsvUpload.Row>> groups = group(read.rows());
        // 同じ人が続けて押したときは、「混み合っている」ではなく、前の処理を待つように出す
        if (lock.busy(user.tenant(), user.userId())) {
            return new Outcome(Refusal.USER_BUSY, List.of(), List.of(), false);
        }
        CsvAdmission.Permit permit = limiter.tryAcquire(kind);
        if (permit == null) {
            return new Outcome(Refusal.BUSY, List.of(), List.of(), false);
        }
        try (permit) {
            Outcome outcome = lockTransaction.execute(status -> {
                if (!lock.tryLock(user.tenant(), user.userId())) {
                    return new Outcome(Refusal.USER_BUSY, List.of(), List.of(), false);
                }
                try {
                    return each(groups, permit, onlyStudent, work);
                } finally {
                    lock.release(user.tenant(), user.userId());
                }
            });
            if (outcome.refusal() == null && !outcome.stopped()) {
                permit.generated(0);
            }
            if (outcome.stopped()) {
                log.info("{}を途中でやめました（理由：時間がかかりすぎる、講義 {} のうち {}）", kind.logName(), groups.size(),
                        outcome.lectures().stream().filter(l -> l.status() != Status.UNPROCESSED).count());
            }
            return outcome;
        }
    }

    private static Outcome each(Map<String, List<CsvUpload.Row>> groups, CsvAdmission.Permit permit,
            String onlyStudent, BiFunction<String, List<CsvUpload.Row>, LectureResult> work) {
        permit.started(groups.size());
        List<LectureResult> results = new ArrayList<>();
        boolean stopped = false;
        for (Map.Entry<String, List<CsvUpload.Row>> group : groups.entrySet()) {
            List<CsvUpload.Row> rows = group.getValue();
            String code = CsvUpload.code(rows.getFirst().get(0));
            if (stopped) {
                results.add(new LectureResult(code, null, Status.UNPROCESSED, List.of(UNPROCESSED), true, rows, 0, 0));
                continue;
            }
            if (code.isEmpty()) {
                // 講義コードのない行は、講義を探さずにエラーにする
                results.add(new LectureResult("", null, Status.ERROR, rows.stream()
                        .map(r -> CsvUpload.lineError(r.lineNo(), "講義コードを書いてください。")).toList(),
                        false, rows, 0, 0));
                continue;
            }
            List<String> otherStudents = otherStudentErrors(rows, onlyStudent);
            if (!otherStudents.isEmpty()) {
                // ほかの学生の行がある講義は、講義を探さずにエラーにする（講義の単位で止める）
                results.add(new LectureResult(code, null, Status.ERROR, otherStudents, false, rows, 0, 0));
                continue;
            }
            long started = System.nanoTime();
            results.add(work.apply(code, rows));
            // 講義を 1 つ終えるたびに、時間を知らせる（間に合わなければ、残りの講義は処理しない）
            stopped = !permit.chunkDone(1, System.nanoTime() - started);
        }
        return new Outcome(null, List.of(), results, stopped);
    }

    // 学籍番号が onlyStudent でない行のエラー（全角を半角にし、前後の空白を除き、大文字・小文字を区別せずに比べる。onlyStudent が null なら空）
    private static List<String> otherStudentErrors(List<CsvUpload.Row> rows, String onlyStudent) {
        if (onlyStudent == null) {
            return List.of();
        }
        return rows.stream()
                .filter(r -> !CsvUpload.code(r.get(3)).equalsIgnoreCase(onlyStudent))
                .map(r -> CsvUpload.lineError(r.lineNo(), OTHER_STUDENT.formatted(onlyStudent)))
                .toList();
    }

    private static LectureResult fromCheck(LectureAttendanceUpload.LectureCheck check, List<CsvUpload.Row> rows,
            Status status) {
        return new LectureResult(check.lectureCode(), check.lectureName(), status, check.errors(), check.notEditable(),
                rows, check.newPeriods(), 0);
    }

    /**
     * ファイルを読む（見出しは、テンプレートと同じか、その後ろに「エラーの理由」の列があるもの）。
     *
     * @param text ファイルの文字
     * @return 行とファイル全体のエラー
     */
    private CsvUpload.Read read(String text) {
        Csv.Parsed parsed = Csv.parse(text);
        List<String> header = AttendanceCsv.COLUMNS;
        if (parsed.error().isEmpty() && !parsed.records().isEmpty()) {
            List<String> first = parsed.records().getFirst().stream().map(String::strip).toList();
            if (first.size() == AttendanceCsv.COLUMNS.size() + 1 && first.subList(0, AttendanceCsv.COLUMNS.size()).equals(AttendanceCsv.COLUMNS)
                    && REASON.equals(first.getLast())) {
                List<String> withReason = new ArrayList<>(AttendanceCsv.COLUMNS);
                withReason.add(REASON);
                header = withReason;
            }
        }
        return CsvUpload.read(text, header, limits.attendances().bulk().maxRows());
    }

    // 講義コード（全角を半角にし、前後の空白を除き、小文字にしたもの）でまとめる。ファイルに最初に出てきた順
    private static Map<String, List<CsvUpload.Row>> group(List<CsvUpload.Row> rows) {
        Map<String, List<CsvUpload.Row>> groups = new LinkedHashMap<>();
        for (CsvUpload.Row row : rows) {
            groups.computeIfAbsent(CsvUpload.code(row.get(0)).toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(row);
        }
        return groups;
    }

    /**
     * 登録しなかった講義の行の CSV を作る（アップロードと同じ 5 列と、最後に「エラーの理由」。BOM なし。送るときに付ける）。
     *
     * <p>エラーのある講義は、エラーのない行も入れる（講義の単位で止めるので、直して出し直すときにそろっている必要がある）。
     * 理由は、エラーのある行にだけ書く。講義全体の理由（変えられない講義・登録できなかった・未処理）は、どの行にも書く。
     *
     * @param outcome 確かめ・登録の結果
     * @return CSV の文字。登録しなかった講義がなければ空の文字
     */
    static String errorCsv(Outcome outcome) {
        List<LectureResult> notSaved = outcome.lectures().stream().filter(LectureResult::notSaved).toList();
        if (notSaved.isEmpty()) {
            return "";
        }
        try {
            StringWriter out = new StringWriter();
            List<String> header = new ArrayList<>(AttendanceCsv.COLUMNS);
            header.add(REASON);
            Csv.writeLine(out, header);
            for (LectureResult lecture : notSaved) {
                for (CsvUpload.Row row : lecture.rows()) {
                    List<String> values = new ArrayList<>(row.values().subList(0, AttendanceCsv.COLUMNS.size()));
                    values.add(reason(lecture, row.lineNo()));
                    Csv.writeLine(out, values);
                }
            }
            return out.toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // その行の理由（講義全体の理由はどの行にも、行のエラーはその行にだけ。「N 行目：」は外す）
    private static String reason(LectureResult lecture, int lineNo) {
        if (lecture.lectureWide()) {
            return String.join(" ", lecture.messages());
        }
        String prefix = CsvUpload.lineError(lineNo, "");
        return String.join(" ", lecture.messages().stream()
                .filter(m -> m.startsWith(prefix))
                .map(m -> m.substring(prefix.length()))
                .toList());
    }
}
