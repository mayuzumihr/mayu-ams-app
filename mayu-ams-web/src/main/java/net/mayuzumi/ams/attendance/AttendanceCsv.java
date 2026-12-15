package net.mayuzumi.ams.attendance;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.ui.Model;

import net.mayuzumi.ams.attendance.AttendanceRepository.GridCell;
import net.mayuzumi.ams.attendance.AttendanceRepository.StatusItem;
import net.mayuzumi.ams.lecture.LecturePeriodRepository.PeriodKey;
import net.mayuzumi.ams.lecture.LecturePeriodRepository;
import net.mayuzumi.ams.lecture.LectureRow;
import net.mayuzumi.ams.lecture.LectureStudentRepository;
import net.mayuzumi.ams.lecture.PeriodItem;
import net.mayuzumi.ams.tenant.CodeRuleDirectory;
import net.mayuzumi.ams.tenant.LecturePeriodRuleDirectory;
import net.mayuzumi.ams.tenant.TenantCalendar;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.web.CsvUpload;
import net.mayuzumi.ams.web.CsvUploadLimits;

/**
 * 講義の出席の CSV ファイルのアップロード（列・テンプレートファイル・チェック）と、出席データのダウンロードの行。流れは {@link CsvUpload}。
 *
 * <p>1 つの講義の画面から開き、その講義の出席だけを保存する。列は 講義コード・実施日・時限・学籍番号・出席区分
 * （{@code t_attendances} の主キーと同じ順）で、講義コードが開いている講義と違う行はエラー
 * （ほかの講義のファイルを間違えてアップロードしないように。全角・大文字・小文字は直して比べる）。
 *
 * <p>学生はその講義の履修者だけ。講義にない実施日・時限は、登録のときに追加する（時限は 1〜テナントの時限の最大番号）。
 * ほかのアップロードと違い、すでにある出席は上書きする（出席の一覧の保存と同じ。{@link AttendanceRepository#saveWithPeriods}）。
 * ファイルの中で同じ学生・実施日・時限の行（学籍番号の大文字・小文字だけが違うものも）はエラー。行の数の上限は {@code ams.csv.upload.attendances.lecture.max-rows}（{@link CsvUploadLimits}）。
 */
@Component
public class AttendanceCsv {

    /** 画面に出す対象の名前。 */
    static final String SUBJECT = "出席";
    private static final int SAMPLES = 3;
    // 確認の画面の「今の出席区分」の欄で、講義にない（登録のときに追加する）実施日・時限
    private static final String NEW_PERIOD = "（新しい実施日・時限）";
    // 出席区分コードの文字数（t_attendance_statuses.status_code は CHAR(3)）
    private static final int STATUS_CODE_LENGTH = 3;
    // 実施日は 2026-10-05 か、Excel で保存したときの 2026/10/5 の形
    private static final Pattern DATE = Pattern.compile("(\\d{4})[-/](\\d{1,2})[-/](\\d{1,2})");
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    // 列の位置（t_attendances の主キーの順：講義コード・実施日・時限・学籍番号、そのあとに出席区分）。COLUMNS の並びと同じ
    private static final int LECTURE_CODE = 0;
    private static final int LECTURE_DATE = 1;
    private static final int PERIOD_NO = 2;
    private static final int STUDENT_CODE = 3;
    private static final int STATUS_CODE = 4;

    /** 学生の詳細からのアップロードで、講義にない実施日・時限の行に出す文（{@code %s} は「2026-10-05 3 限」の形）。 */
    static final String NO_NEW_PERIOD = "%s は、この講義の実施日・時限にありません（学生の詳細からは実施日・時限を追加できません。講義の詳細で追加してから、もう一度アップロードしてください）。";

    /**
     * 出席の CSV の列の名前（並びは列の位置と同じ）。講義ごとの出席の CSV とファイル操作の一括の CSV で共通
     * （見出しの確かめ・テンプレート・ダウンロード。名前はここだけに書く。2026-12-04）。
     */
    public static final List<String> COLUMNS = List.of("講義コード", "実施日", "時限", "学籍番号", "出席区分");

    /**
     * 保存する 1 件（チェックしたあとの値）。
     *
     * @param studentCode 学籍番号（登録されている形）
     * @param lectureDate 実施日
     * @param periodNo    時限
     * @param statusCode  出席区分コード（登録されている形）
     */
    record Entry(String studentCode, LocalDate lectureDate, int periodNo, String statusCode) {

        /**
         * 出席の保存の形にする。
         *
         * @return 出席の 1 マス
         */
        GridCell cell() {
            return new GridCell(studentCode, lectureDate, periodNo, statusCode);
        }
    }

    /**
     * 出席のファイルのチェックの結果。
     *
     * @param checked    行のチェックの結果
     * @param newPeriods 講義にない（登録のときに追加する）実施日・時限（日付・時限の順）
     */
    record Result(CsvUpload.Checked<Entry> checked, List<PeriodKey> newPeriods) {
    }

    private final AttendanceRepository attendances;
    private final LecturePeriodRepository periods;
    private final LectureStudentRepository students;
    private final CodeRuleDirectory codeRules;
    private final LecturePeriodRuleDirectory periodRules;
    private final TenantCalendar calendar;
    private final CsvUploadLimits limits;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param attendances 出席のリポジトリ（出席区分と、出席データのダウンロードの行を読む）
     * @param periods     実施日・時限のリポジトリ
     * @param students    履修者のリポジトリ
     * @param codeRules   学籍番号のルールを読む部品（見本の行に使う）
     * @param periodRules 時限の最大番号を読む部品
     * @param calendar    今日の日付を読む部品（見本の行に使う）
     * @param limits      アップロードの上限
     */
    AttendanceCsv(AttendanceRepository attendances, LecturePeriodRepository periods,
            LectureStudentRepository students, CodeRuleDirectory codeRules, LecturePeriodRuleDirectory periodRules,
            TenantCalendar calendar, CsvUploadLimits limits) {
        this.attendances = attendances;
        this.periods = periods;
        this.students = students;
        this.codeRules = codeRules;
        this.periodRules = periodRules;
        this.calendar = calendar;
        this.limits = limits;
    }

    /**
     * CSV の列を作る。
     *
     * @param tenant  ログインしている人のテナント
     * @param lecture 開いている講義（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @return CSV の列（講義コード・実施日・時限・学籍番号・出席区分）
     */
    List<CsvUpload.Column> columns(TenantContext tenant, LectureRow lecture) {
        return List.of(
                new CsvUpload.Column(COLUMNS.get(LECTURE_CODE), true, "この講義の講義コード（" + lecture.lectureCode()
                        + "）。違う講義コードの行はエラー"),
                new CsvUpload.Column(COLUMNS.get(LECTURE_DATE), true, "yyyy-MM-dd か yyyy/MM/dd の形（月・日は 1 桁でもよい）。講義にない実施日・時限は、登録のときに追加する"),
                new CsvUpload.Column(COLUMNS.get(PERIOD_NO), true, "1〜" + periodRules.maxPeriodNo(tenant) + " の数字"),
                new CsvUpload.Column(COLUMNS.get(STUDENT_CODE), true, "この講義の履修者の学籍番号（" + codeRules.studentCode(tenant).description() + "）"),
                new CsvUpload.Column(COLUMNS.get(STATUS_CODE), true, "出席区分コード（下の「選択肢のコード」。例：001）。"
                        + "前の 0 は省いてもよい（1 は 001 として読む）"));
    }

    // 確認の画面の列（ファイルと同じ順。今の出席区分も出す。講義コードはすべての行で同じなので出さない）
    private static List<CsvUpload.Column> previewColumns() {
        return List.of(
                new CsvUpload.Column(COLUMNS.get(LECTURE_DATE), true, ""),
                new CsvUpload.Column(COLUMNS.get(PERIOD_NO), true, ""),
                new CsvUpload.Column(COLUMNS.get(STUDENT_CODE), true, ""),
                new CsvUpload.Column("氏名", false, ""),
                new CsvUpload.Column("今の出席区分", false, ""),
                new CsvUpload.Column(COLUMNS.get(STATUS_CODE), true, ""));
    }

    /**
     * アップロードの画面（手順 1：ファイルの選択）を出す。出席区分のコードの一覧も出し、戻り先は講義の詳細にする。
     *
     * @param tenant  ログインしている人のテナント
     * @param lecture 開いている講義（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @param errors  前の送信のエラー（はじめて開いたときは空）
     * @param model   画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     */
    String showForm(TenantContext tenant, LectureRow lecture, List<String> errors, Model model) {
        addLecture(lecture, model);
        List<CsvUpload.Choice> choices = attendances.findStatuses(tenant).stream()
                .map(s -> new CsvUpload.Choice(s.statusCode(), s.statusName()))
                .toList();
        return CsvUpload.showForm(model, SUBJECT, basePath(lecture), columns(tenant, lecture), List.of(
                "講義「" + lecture.lectureName() + "」（" + lecture.lectureCode() + "）の出席を保存します。"
                        + "講義コードの欄には、どの行もこの講義の講義コードを書いてください。",
                "講義にない実施日・時限は、登録のときに追加します（画面から追加したときと同じく、履修者全員の出席を未入力で作成し、"
                        + "そのあとファイルの出席区分を保存します）。",
                "すでに入力されている出席は、ファイルの出席区分で上書きします。ファイルにない学生・実施日・時限の出席は変わりません。",
                "未入力（" + attendances.unrecordedCode(tenant) + "）にすると、入力した出席を未入力に戻します。"),
                List.of(new CsvUpload.Choices(COLUMNS.get(STATUS_CODE), choices)), errors, limits,
                limits.attendances().lecture());
    }

    /**
     * 内容の確認の画面（手順 2：内容の確認）を出す。追加する実施日・時限があれば、その一覧も出す。
     *
     * @param lecture 開いている講義
     * @param result  チェックの結果
     * @param text    ファイルの文字（hidden の欄に入れ、「登録」でもう一度チェックする）
     * @param model   画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     */
    String showConfirm(LectureRow lecture, Result result, String text, Model model) {
        addLecture(lecture, model);
        if (!result.newPeriods().isEmpty()) {
            model.addAttribute("confirmNotes", List.of("講義にない次の " + result.newPeriods().size()
                    + " 件の実施日・時限を追加します（履修者全員の出席を未入力で作成します）："
                    + result.newPeriods().stream().map(AttendanceCsv::label).collect(Collectors.joining("、"))));
        }
        return CsvUpload.showConfirm(model, SUBJECT, basePath(lecture), previewColumns(), result.checked().preview(),
                text);
    }

    /**
     * 実施日・時限を、画面に出す文字にする。
     *
     * @param key 実施日・時限
     * @return 例：「2026-10-05 3 限」
     */
    static String label(PeriodKey key) {
        return key.lectureDate() + " " + key.periodNo() + " 限";
    }

    // アップロードの画面の戻り先・見出しは、一覧ではなく講義（CsvUpload の画面は、ふだんは「← 〇〇一覧」）
    private static void addLecture(LectureRow lecture, Model model) {
        model.addAttribute("listUrl", "/lectures/" + lecture.lectureCode());
        model.addAttribute("backLabel", "← " + lecture.lectureName());
        model.addAttribute("updatesExisting", true);
    }

    /**
     * 講義の出席の画面のパスを返す。
     *
     * @param lecture 講義
     * @return {@code /lectures/{講義コード}/attendances}（出席の一覧。アップロードの画面はこの下）
     */
    static String basePath(LectureRow lecture) {
        return "/lectures/" + lecture.lectureCode() + "/attendances";
    }

    /**
     * テンプレートファイルの見本の 3 行を作る。
     *
     * <p>講義コードはこの講義、学籍番号はテナントのルールに合う見本（履修者ではないので、消さずにアップロードするとエラーになる）、
     * 実施日・時限は講義の最初の時限（なければ今日の 1 限）、出席区分は未入力のほかの区分を表示順に。
     *
     * @param tenant  ログインしている人のテナント
     * @param lecture 開いている講義（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @return 見本の行
     */
    List<List<String>> samples(TenantContext tenant, LectureRow lecture) {
        List<PeriodItem> lecturePeriods = periods.findPeriods(tenant, lecture.lectureCode());
        LocalDate date = lecturePeriods.isEmpty() ? calendar.today(tenant) : lecturePeriods.getFirst().lectureDate();
        int periodNo = lecturePeriods.isEmpty() ? 1 : lecturePeriods.getFirst().periodNo();
        String unrecordedCode = attendances.unrecordedCode(tenant);
        List<String> statuses = attendances.findStatuses(tenant).stream()
                .map(StatusItem::statusCode)
                .filter(code -> !unrecordedCode.equalsIgnoreCase(code))
                .toList();
        List<List<String>> samples = new ArrayList<>();
        for (int i = 0; i < SAMPLES; i++) {
            String status = statuses.isEmpty() ? unrecordedCode : statuses.get(i % statuses.size());
            samples.add(List.of(lecture.lectureCode(), date.toString(), String.valueOf(periodNo),
                    codeRules.studentCode(tenant).example(i + 1), status));
        }
        return samples;
    }

    /**
     * 出席データのダウンロードの行を作る。
     *
     * <p>講義に登録されている出席の行すべて（未入力の区分の行も含む。行がない学生は出さない）を、
     * テンプレートファイルと同じ列の順で、実施日・時限・学籍番号の順に並べる。
     *
     * @param tenant  ログインしている人のテナント
     * @param lecture 開いている講義（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @return ダウンロードの行
     */
    List<List<String>> records(TenantContext tenant, LectureRow lecture) {
        return attendances.findRecords(tenant, lecture.lectureCode()).stream()
                .map(c -> List.of(lecture.lectureCode(), c.lectureDate().toString(), String.valueOf(c.periodNo()),
                        c.studentCode(), c.statusCode()))
                .toList();
    }

    /**
     * ファイルの文字を読み、すべての行をチェックする（DB は読むだけ）。
     *
     * <p>確認の画面の「次へ」と、「登録」でもう一度チェックするときに使う。
     *
     * @param tenant  ログインしている人のテナント
     * @param lecture 開いている講義（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @param text    ファイルの文字
     * @return チェックの結果（エラーが 1 つでもあれば、保存しない）
     */
    Result check(TenantContext tenant, LectureRow lecture, String text) {
        List<CsvUpload.Column> columns = columns(tenant, lecture);
        CsvUpload.Read read = CsvUpload.read(text, columns.stream().map(CsvUpload.Column::name).toList(),
                limits.attendances().lecture().maxRows());
        if (!read.errors().isEmpty()) {
            return failed(read.errors());
        }
        return checkRows(tenant, lecture, read.rows());
    }

    /**
     * 1 つの講義の行をチェックする（DB は読むだけ）。確認の画面の表（今の出席区分も）も作る。
     *
     * <p>{@link #check}（講義ごとの出席の CSV）で使う。行の列は、講義コード・実施日・時限・学籍番号・出席区分の順
     * （6 列目より後ろは読まない）。講義コードが {@code lecture} と違う行はエラー。
     *
     * @param tenant  ログインしている人のテナント
     * @param lecture 講義（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @param rows    チェックする行
     * @return チェックの結果（エラーが 1 つでもあれば、保存しない。エラーは「N 行目：…」の形）
     */
    Result checkRows(TenantContext tenant, LectureRow lecture, List<CsvUpload.Row> rows) {
        return checkRows(tenant, lecture, rows, true, true);
    }

    /**
     * 1 つの講義の行をチェックする（DB は読むだけ）。確認の画面の表は作らない（{@link Result} の {@code preview} は空）。
     *
     * <p>ファイル操作の一括アップロード（講義ごとにまとめた行）で使う。決まりは {@link #checkRows(TenantContext, LectureRow, List)} と同じ。
     * 確認の画面の表の「今の出席区分」のために講義の出席をすべて読むことをしないので、出席の多い講義でも速い（2026-12-04）。
     *
     * @param tenant  ログインしている人のテナント
     * @param lecture 講義（{@link net.mayuzumi.ams.lecture.LectureGuard} で確かめたもの）
     * @param rows    チェックする行
     * @param addPeriods 講義にない実施日・時限を追加するか（学生の詳細からのアップロードは {@code false}。そのときは、講義にない実施日・時限の行をエラーにする）
     * @return チェックの結果（エラーが 1 つでもあれば、保存しない。エラーは「N 行目：…」の形）
     */
    Result checkRowsWithoutPreview(TenantContext tenant, LectureRow lecture, List<CsvUpload.Row> rows,
            boolean addPeriods) {
        return checkRows(tenant, lecture, rows, false, addPeriods);
    }

    private Result checkRows(TenantContext tenant, LectureRow lecture, List<CsvUpload.Row> rows, boolean withPreview,
            boolean addPeriods) {
        // 履修者（小文字の学籍番号 → 学生）、時限、時限の最大番号、出席区分、今の出席（確認の画面の表を作るときだけ）。
        // 履修者と時限は、出席を集計しない軽い SQL で読む（2026-12-04）
        Map<String, LectureStudentRepository.EnrolledStudent> enrolled = new HashMap<>();
        for (LectureStudentRepository.EnrolledStudent s : students.findEnrolled(tenant, lecture.lectureCode())) {
            enrolled.put(s.studentCode().toLowerCase(Locale.ROOT), s);
        }
        Set<PeriodKey> lecturePeriods = new HashSet<>(periods.findPeriodKeys(tenant, lecture.lectureCode()));
        int maxPeriodNo = periodRules.maxPeriodNo(tenant);
        Map<String, StatusItem> statuses = new LinkedHashMap<>();
        for (StatusItem s : attendances.findStatuses(tenant)) {
            statuses.put(s.statusCode().toLowerCase(Locale.ROOT), s);
        }
        Map<String, String> current = new HashMap<>();
        String unrecordedCode = withPreview ? attendances.unrecordedCode(tenant) : null;
        if (withPreview) {
            for (GridCell c : attendances.findByLecture(tenant, lecture.lectureCode())) {
                current.put(key(c.studentCode(), c.lectureDate(), c.periodNo()), c.statusCode());
            }
        }

        Map<String, Integer> seen = new HashMap<>();
        Set<PeriodKey> newPeriods = new LinkedHashSet<>();
        List<Entry> entries = new ArrayList<>();
        List<List<String>> preview = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (CsvUpload.Row row : rows) {
            int before = errors.size();
            String lectureCode = CsvUpload.code(row.get(LECTURE_CODE));
            if (lectureCode.isEmpty()) {
                errors.add(CsvUpload.lineError(row.lineNo(), "講義コードを書いてください。"));
            } else if (!lectureCode.equalsIgnoreCase(lecture.lectureCode())) {
                errors.add(CsvUpload.lineError(row.lineNo(), "講義コード「" + lectureCode + "」は、この講義（"
                        + lecture.lectureCode() + "）ではありません。"));
            }
            Optional<LocalDate> date = parseDate(CsvUpload.code(row.get(LECTURE_DATE)));
            if (date.isEmpty()) {
                errors.add(CsvUpload.lineError(row.lineNo(), "実施日「" + CsvUpload.code(row.get(LECTURE_DATE))
                        + "」は、yyyy-MM-dd か yyyy/MM/dd の形（月・日は 1 桁でもよい）で書いてください。"));
            }
            String periodText = CsvUpload.code(row.get(PERIOD_NO));
            Integer periodNo = parsePeriod(periodText);
            if (periodNo == null || periodNo < 1 || periodNo > maxPeriodNo) {
                errors.add(CsvUpload.lineError(row.lineNo(), "時限「" + periodText + "」は、1〜" + maxPeriodNo
                        + " の数字で書いてください。"));
                periodNo = null;
            }
            String code = CsvUpload.code(row.get(STUDENT_CODE));
            LectureStudentRepository.EnrolledStudent student = enrolled.get(code.toLowerCase(Locale.ROOT));
            if (code.isEmpty()) {
                errors.add(CsvUpload.lineError(row.lineNo(), "学籍番号を書いてください。"));
            } else if (student == null) {
                errors.add(CsvUpload.lineError(row.lineNo(), "学籍番号「" + code + "」は、この講義の履修者ではありません。"));
            }
            String statusText = CsvUpload.code(row.get(STATUS_CODE));
            Optional<StatusItem> status = findStatus(statuses, statusText);
            if (status.isEmpty()) {
                errors.add(CsvUpload.lineError(row.lineNo(), statusText.isEmpty() ? "出席区分を書いてください。"
                        : "出席区分「" + statusText + "」は、登録されていません。"));
            }
            if (student != null && date.isPresent() && periodNo != null) {
                String key = key(student.studentCode(), date.get(), periodNo);
                Integer first = seen.putIfAbsent(key, row.lineNo());
                if (first != null) {
                    errors.add(CsvUpload.lineError(row.lineNo(), "学籍番号「" + code + "」の " + date.get() + " "
                            + periodNo + " 限は、" + first + " 行目と同じです。"));
                }
            }
            if (errors.size() == before) {
                PeriodKey period = new PeriodKey(date.get(), periodNo);
                boolean isNew = !lecturePeriods.contains(period);
                if (isNew && !addPeriods) {
                    // 学生の詳細からは、実施日・時限を追加しない（追加すると、ほかの履修者全員の出席の行も作るため。2026-12-08）
                    errors.add(CsvUpload.lineError(row.lineNo(), NO_NEW_PERIOD.formatted(label(period))));
                    continue;
                }
                if (isNew) {
                    newPeriods.add(period);
                }
                entries.add(new Entry(student.studentCode(), date.get(), periodNo, status.get().statusCode()));
                if (!withPreview) {
                    continue;
                }
                String now = isNew ? NEW_PERIOD : statusLabel(statuses, current.getOrDefault(
                        key(student.studentCode(), date.get(), periodNo), unrecordedCode));
                preview.add(List.of(String.valueOf(row.lineNo()), date.get().toString(), periodNo + " 限",
                        student.studentCode(), student.studentName(), now, statusLabel(statuses, status.get().statusCode())));
            }
        }
        // 時限を足すと履修者全員の未入力の行を作るので、未入力の区分が登録されていなければ止める（確認の画面と登録の両方）
        if (errors.isEmpty() && !newPeriods.isEmpty()) {
            attendances.unrecordedMissingError(tenant, "講義にない実施日・時限を追加できません").ifPresent(errors::add);
        }
        if (!errors.isEmpty()) {
            return failed(errors);
        }
        List<PeriodKey> sorted = newPeriods.stream()
                .sorted((a, b) -> a.lectureDate().equals(b.lectureDate())
                        ? Integer.compare(a.periodNo(), b.periodNo())
                        : a.lectureDate().compareTo(b.lectureDate()))
                .toList();
        return new Result(new CsvUpload.Checked<>(entries, preview, List.of()), sorted);
    }

    private static Result failed(List<String> errors) {
        return new Result(new CsvUpload.Checked<>(List.of(), List.of(), errors), List.of());
    }

    private static String key(String studentCode, LocalDate lectureDate, int periodNo) {
        return lectureDate + "_" + periodNo + "_" + studentCode.toLowerCase(Locale.ROOT);
    }

    /**
     * 実施日の欄を読む。
     *
     * @param text 欄の値（2026-10-05・2026/10/5 の形。月・日は 1 桁でもよい）
     * @return 日付。形が違うとき、ない日付（2 月 30 日など）のときは空
     */
    static Optional<LocalDate> parseDate(String text) {
        Matcher m = DATE.matcher(text);
        if (!m.matches()) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3))));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    // 時限の数字。数字でないか、大きすぎれば null（範囲は呼ぶ側で、テナントの時限の最大番号と比べる）
    private static Integer parsePeriod(String text) {
        if (!DIGITS.matcher(text).matches() || text.length() > 3) {
            return null;
        }
        return Integer.parseInt(text);
    }

    /**
     * 出席区分の欄を読む。
     *
     * <p>大文字・小文字を区別せずに探し、なければ、数字だけで 3 文字より短いものは前を 0 で埋めて探す
     * （Excel で開くと 001 が 1 になるため。1 → 001、12 → 012）。
     *
     * @param statuses テナントの出席区分（小文字にしたコード → 出席区分）
     * @param text     欄の値
     * @return 出席区分。見つからなければ空
     */
    static Optional<StatusItem> findStatus(Map<String, StatusItem> statuses, String text) {
        if (text.isEmpty()) {
            return Optional.empty();
        }
        StatusItem found = statuses.get(text.toLowerCase(Locale.ROOT));
        if (found == null && DIGITS.matcher(text).matches() && text.length() < STATUS_CODE_LENGTH) {
            found = statuses.get("0".repeat(STATUS_CODE_LENGTH - text.length()) + text);
        }
        return Optional.ofNullable(found);
    }

    private static String statusLabel(Map<String, StatusItem> statuses, String code) {
        StatusItem s = statuses.get(code.toLowerCase(Locale.ROOT));
        return s == null ? code : code + " " + s.statusName();
    }
}
