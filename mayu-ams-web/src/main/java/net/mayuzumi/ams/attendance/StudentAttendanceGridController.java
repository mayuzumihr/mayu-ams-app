package net.mayuzumi.ams.attendance;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import net.mayuzumi.ams.attendance.AttendanceRepository.GridCell;
import net.mayuzumi.ams.attendance.AttendanceRepository.StatusItem;
import net.mayuzumi.ams.attendance.StudentAttendanceRepository.Cell;
import net.mayuzumi.ams.attendance.StudentAttendanceRepository.Slot;
import net.mayuzumi.ams.lecture.LectureGuard;
import net.mayuzumi.ams.lecture.LectureRow;
import net.mayuzumi.ams.lecture.PeriodItem;
import net.mayuzumi.ams.lecture.PeriodMonths;
import net.mayuzumi.ams.lecture.StudentItem;
import net.mayuzumi.ams.student.StudentDirectory;
import net.mayuzumi.ams.student.StudentLecture;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.web.NotFoundException;
import net.mayuzumi.ams.web.PeriodInput;
import net.mayuzumi.ams.web.RememberedConditions;

/**
 * 学生の出席の一覧の画面（{@code /students/{学籍番号}/attendances}、講義が縦、実施日・時限が横。2026-12-08。利用者の指示）。
 *
 * <p>講義の出席の一覧（{@link AttendanceGridController}）と同じ作りで、1 か月ごとの表、マスを押して区分を選ぶメニュー、
 * 変えたマスだけを送る形、2 か月目からはスクロールで近づいたときに読み込む形（{@code static/js/attendance-grid.js}）。違うところ：
 * <ul>
 *   <li>列は、その学生の講義のどれかに時限がある実施日・時限だけ。マスがあるのは、その講義に時限がある所だけで、ほかは空欄</li>
 *   <li>月の表に出す講義は、その月に時限がある講義だけ</li>
 *   <li>見出しの「一括」は日付ごとで、その日の全部の講義（変えられるもの）を同じ区分にする（画面の選択を変えるだけ）。時限のコピーはない</li>
 *   <li>期間（開始日・終了日。出席率リスト・ファイル操作と同じ欄。{@link GridPeriod}）で実施日・時限の列を絞る（2026-12-08。利用者の指示。前は講義の属性）。
 *     何も入れなければ、すべての月を出す。「期間を記憶する」で覚える（{@link RememberedConditions.Menu#STUDENT_ATTENDANCES}。出席率リストと同じ決まり）</li>
 *   <li>講義ごとに変えられるかが違う（{@link LectureGuard} と同じ判定）。変えられない講義のマスは区分名の札だけ</li>
 * </ul>
 *
 * <p>見られる学生は学生の詳細の画面と同じ範囲（ほかは 404）、出す講義も学生の詳細の「履修している講義」と同じ範囲（担当以外の講義を見られない人には担当の講義だけ）。
 * どちらも学生の詳細と同じ入口（{@link StudentDirectory}）で読み、講義ごとに変えられるかは {@link LectureGuard#editableLectures} で決める（2026-12-09）。
 * 送る欄は {@code a_実施日_時限_講義コード}（講義コードに "_" があってもよいように、最後に置く）。学生は URL で決まる。
 * 保存では、送られた講義ごとに {@link LectureGuard#requireEdit} で確かめ、変えられない講義が 1 つでもあれば、どれも保存せずに 403（見られない講義は 404）。
 */
@Controller
@RequestMapping("/students/{studentCode}/attendances")
class StudentAttendanceGridController {

    /** 入力欄の名前の頭。a_実施日_時限_講義コード */
    private static final String CELL_PARAM = "a_";

    private final StudentAttendanceRepository repository;
    private final StudentDirectory students;
    private final AttendanceRepository attendances;
    private final LectureGuard guard;
    private final RememberedConditions conditionMemory;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param repository      学生の出席の一覧で読むもの
     * @param students        見られる学生と講義の出席の集計を読む入口（学生の詳細と共通）
     * @param attendances     出席のリポジトリ（区分の選択肢・保存）
     * @param guard           講義を扱えるかの判定
     * @param conditionMemory 条件の記憶（期間の cookie）
     */
    StudentAttendanceGridController(StudentAttendanceRepository repository, StudentDirectory students,
            AttendanceRepository attendances, LectureGuard guard, RememberedConditions conditionMemory) {
        this.repository = repository;
        this.students = students;
        this.attendances = attendances;
        this.guard = guard;
        this.conditionMemory = conditionMemory;
    }

    /**
     * 学生（見出しに出す）。
     *
     * @param studentCode 学籍番号（登録されている形）
     * @param studentName 氏名
     */
    record Student(String studentCode, String studentName) {
    }

    /**
     * 一覧の 1 行の講義。
     *
     * @param lectureCode 講義コード
     * @param lectureName 講義名
     * @param editable    この人がこの講義の出席を変えられるか
     * @param whole       講義全体での出席の集計（{@link StudentItem#ratePercent()}・{@link StudentItem#rateText()} で出す）
     */
    record Row(String lectureCode, String lectureName, boolean editable, StudentItem whole) {
    }

    /**
     * 見出しの日付と、その日の時限（列）。
     *
     * @param lectureDate 実施日
     * @param shortDate   見出しに出す日付（例：「10/5（月）」）
     * @param periods     その日の時限（どれかの講義に時限がある番号だけ、小さい順）
     */
    record DateColumns(LocalDate lectureDate, String shortDate, List<Integer> periods) {
    }

    /**
     * 月（月ごとの見出し・保存のボタンの段・読み込む表）。
     *
     * @param label      月の名前（例：「2026 年 10 月」）
     * @param shortLabel 移動のリンクと月の出席率の見出しに出す月の名前（例：「10 月」。月が 2 つ以上の年にまたがるときは「2025/10 月」）
     * @param anchor     月の表の上の保存のボタンの段の {@code id}（例：{@code month-2026-10}）
     * @param month      月
     * @param src        月の表を受け取る URL（アプリの中のパス。期間の条件を付ける）
     * @param rows       その月に時限がある講義の数（読み込む前の枠の高さの見込みに使う）
     */
    record MonthLink(String label, String shortLabel, String anchor, YearMonth month, String src, int rows) {
    }

    /**
     * 1 か月分の表。
     *
     * @param month       月
     * @param dates       列（日付ごと）
     * @param rows        その月に時限がある講義
     * @param slots       マスがある所（{@link #key} の集まり）
     * @param statusByKey マスの今の（保存してある）出席区分（出席の行があるマスだけ）
     * @param monthRates  講義コード（大文字）→ その月の出席の集計
     * @param unrecordedCode テナントの未入力の出席区分コード（出席の行がないマスに出す）
     */
    record MonthTable(MonthLink month, List<DateColumns> dates, List<Row> rows, Set<String> slots,
            Map<String, String> statusByKey, Map<String, StudentItem> monthRates, String unrecordedCode) {

        /**
         * マスがあるか（その講義にその時限があるか）。
         *
         * @param lectureCode 講義コード
         * @param lectureDate 実施日
         * @param periodNo    時限
         * @return あれば {@code true}
         */
        public boolean has(String lectureCode, LocalDate lectureDate, int periodNo) {
            return slots.contains(key(lectureCode, lectureDate, periodNo));
        }

        /**
         * マスの今の出席区分を返す。
         *
         * @param lectureCode 講義コード
         * @param lectureDate 実施日
         * @param periodNo    時限
         * @return 出席区分コード。出席の行がなければ未入力の区分
         */
        public String statusOf(String lectureCode, LocalDate lectureDate, int periodNo) {
            return statusByKey.getOrDefault(key(lectureCode, lectureDate, periodNo), unrecordedCode);
        }

        /**
         * 講義のその月の出席の集計を返す。
         *
         * @param lectureCode 講義コード
         * @return その月の集計
         */
        public StudentItem rateOf(String lectureCode) {
            return monthRates.getOrDefault(StudentAttendanceRepository.key(lectureCode),
                    new StudentItem(lectureCode, "", 0, 0));
        }

        /**
         * マスを引くキーを作る。
         *
         * @param lectureCode 講義コード（大文字・小文字は区別しないので、大文字にして使う）
         * @param lectureDate 実施日
         * @param periodNo    時限
         * @return 「講義コード_実施日_時限」の形のキー
         */
        static String key(String lectureCode, LocalDate lectureDate, int periodNo) {
            return StudentAttendanceRepository.key(lectureCode) + "_" + lectureDate + "_" + periodNo;
        }
    }

    /**
     * 出席の一覧を出す（{@code GET /students/{学籍番号}/attendances}）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号
     * @param params      画面の入力（{@code from}・{@code to}、{@code run}、{@code remember_period}、{@code clear}）
     * @param request     今のリクエスト（条件を覚える）
     * @param response    今のレスポンス（覚えた期間の cookie を付ける）
     * @param model       画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws NotFoundException その学生がいないとき、見られない学生のとき
     */
    @GetMapping
    String grid(CurrentUser user, @PathVariable String studentCode, @RequestParam Map<String, String> params,
            HttpServletRequest request, HttpServletResponse response, Model model) {
        TenantContext tenant = user.tenant();
        Student student = requireStudent(user, studentCode);
        // 覚えた期間は欄に入れるだけ（一覧は URL の条件で絞る。講義一覧・学生一覧の「属性を記憶する」と同じ）
        RememberedConditions.RateConditions remembered = conditionMemory.conditions(request, response, tenant,
                RememberedConditions.Menu.STUDENT_ATTENDANCES, RememberedConditions.AttrGroup.LECTURE, params,
                values -> Map.of(), PeriodInput::normalized);
        GridPeriod filter = GridPeriod.of(params.containsKey(RememberedConditions.CLEAR) ? Map.of() : params);
        model.addAttribute("student", student);
        Map<String, String> form = remembered.params();
        model.addAttribute("from", form.get("from"));
        model.addAttribute("to", form.get("to"));
        model.addAttribute("rememberPeriod", remembered.period());
        model.addAttribute("error", filter.error().orElse(null));
        model.addAttribute("unrecordedMissing", AttendanceGridController.unrecordedMissing(attendances, tenant));
        addStatuses(tenant, model);
        if (filter.error().isPresent()) {
            // 条件が正しくなければ、一覧は出さない（出席率リスト・ファイル操作と同じ）
            model.addAttribute("rows", List.of());
            model.addAttribute("months", List.of());
            model.addAttribute("anyEditable", false);
            model.addAttribute("table", null);
            return "students/attendances";
        }
        List<Row> rows = rows(user, student);
        List<Slot> slots = repository.findSlots(tenant, codes(rows), filter.from(), filter.to());
        List<MonthLink> months = months(student, filter, slots);

        model.addAttribute("rows", rows);
        model.addAttribute("months", months);
        model.addAttribute("anyEditable", rows.stream().anyMatch(Row::editable));
        model.addAttribute("formAction", path(student, filter));
        model.addAttribute("table", months.isEmpty() ? null : table(tenant, student, rows, months.get(0), slots));
        return "students/attendances";
    }

    /**
     * 1 か月分の表を返す（{@code GET /students/{学籍番号}/attendances/months/{年-月}}）。
     *
     * <p>画面が、スクロールでその月の表に近づいたときに受け取って入れる。期間の条件は URL のもの（覚えた条件は使わない）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号
     * @param month       月（例：{@code 2026-10}）
     * @param params      期間の条件
     * @param model       画面の値を入れるモデル
     * @return 月の表のテンプレートの名前
     * @throws NotFoundException その学生がいないとき、見られない学生のとき、月の形が違うとき、その月に時限がないとき、条件が正しくないとき
     */
    @GetMapping("/months/{month}")
    String month(CurrentUser user, @PathVariable String studentCode, @PathVariable String month,
            @RequestParam Map<String, String> params, Model model) {
        TenantContext tenant = user.tenant();
        Student student = requireStudent(user, studentCode);
        YearMonth ym;
        try {
            ym = YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw new NotFoundException();
        }
        GridPeriod filter = GridPeriod.of(params);
        if (filter.error().isPresent()) {
            throw new NotFoundException();
        }
        List<Row> rows = rows(user, student);
        // 月の名前（年を付けるか）は画面と同じにするため、条件に合うすべての月の時限から決める
        List<Slot> slots = repository.findSlots(tenant, codes(rows), filter.from(), filter.to());
        MonthLink link = months(student, filter, slots).stream().filter(m -> m.month().equals(ym)).findFirst()
                .orElseThrow(NotFoundException::new);
        addStatuses(tenant, model);
        model.addAttribute("student", student);
        model.addAttribute("table", table(tenant, student, rows, link, slots));
        return "students/attendances-month :: table";
    }

    /**
     * 出席を保存する（{@code POST /students/{学籍番号}/attendances}）。
     *
     * <p>入力欄は {@code a_実施日_時限_講義コード}（画面は変えたマスだけを送る）。形の合わない欄は読み飛ばす。
     * 講義ごとに {@link LectureGuard#requireEdit} で確かめてから、すべての講義を 1 つのトランザクションで保存する
     * （{@link AttendanceRepository#saveLectures}。保存のしかたは講義の出席の一覧と同じ）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号
     * @param params      すべての入力（{@code a_} で始まる欄と、戻る画面の期間の条件）
     * @param redirect    結果のメッセージを渡す（変えた件数）
     * @return 出席の一覧へのリダイレクト（同じ期間の条件）
     * @throws NotFoundException その学生がいないとき、見られない学生のとき、見られない講義の欄があるとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが変えられない講義の欄があるとき（どれも保存しない）
     */
    @PostMapping
    String save(CurrentUser user, @PathVariable String studentCode, @RequestParam Map<String, String> params,
            RedirectAttributes redirect) {
        TenantContext tenant = user.tenant();
        Student student = requireStudent(user, studentCode);
        // 講義コード（大文字）→ 送られたマス。講義コードは、確かめたあとで登録されている形にする
        Map<String, List<GridCell>> sent = new LinkedHashMap<>();
        Map<String, String> sentCode = new HashMap<>();
        params.forEach((name, value) -> {
            if (!name.startsWith(CELL_PARAM)) {
                return;
            }
            String[] parts = name.split("_", 4);
            if (parts.length != 4 || parts[3].isEmpty()) {
                return;
            }
            try {
                GridCell cell = new GridCell(student.studentCode(), LocalDate.parse(parts[1]),
                        Integer.parseInt(parts[2]), value);
                String key = StudentAttendanceRepository.key(parts[3]);
                sent.computeIfAbsent(key, k -> new ArrayList<>()).add(cell);
                sentCode.putIfAbsent(key, parts[3]);
            } catch (DateTimeParseException | NumberFormatException e) {
                // 画面から送られる形ではないので、読み飛ばす
            }
        });
        // 先にすべての講義を確かめる（変えられない講義が 1 つでもあれば、どれも保存しない）
        Map<String, List<GridCell>> cellsByLecture = new LinkedHashMap<>();
        sent.forEach((key, cells) -> {
            LectureRow lecture = guard.requireEdit(user, sentCode.get(key));
            cellsByLecture.computeIfAbsent(lecture.lectureCode(), k -> new ArrayList<>()).addAll(cells);
        });
        int changed = attendances.saveLectures(tenant, cellsByLecture);
        redirect.addFlashAttribute("message", "出席を保存しました（" + changed + " 件を変更）。");
        GridPeriod filter = GridPeriod.of(params);
        return "redirect:" + path(student, filter.error().isPresent() ? GridPeriod.ALL : filter);
    }

    // 見られる学生を読む（ほかは 404。学生の詳細と同じ入口）
    private Student requireStudent(CurrentUser user, String studentCode) {
        return students.findVisible(user.tenant(), studentCode, user.studentViewerId())
                .map(s -> new Student(s.studentCode(), s.fullName()))
                .orElseThrow(NotFoundException::new);
    }

    // 一覧の行の講義（学生の詳細の「履修している講義」と同じ）と、変えられるか（LectureGuard で決める）
    private List<Row> rows(CurrentUser user, Student student) {
        List<StudentLecture> lectures = students.findLectures(user.tenant(), student.studentCode(),
                user.lectureViewerId());
        Set<String> editable = guard.editableLectures(user,
                lectures.stream().map(StudentLecture::lectureCode).toList());
        return lectures.stream()
                .map(l -> new Row(l.lectureCode(), l.lectureName(),
                        editable.contains(StudentAttendanceRepository.key(l.lectureCode())),
                        new StudentItem(l.lectureCode(), l.lectureName(), l.attended(), l.required())))
                .toList();
    }

    private static List<String> codes(List<Row> rows) {
        return rows.stream().map(Row::lectureCode).toList();
    }

    // 時限のある月（月の順）。月が 2 つ以上の年にまたがるときは、短い名前に年を付ける（「2025/10 月」。同じ「10 月」が 2 つ出ないように。2026-12-08。利用者の指示）
    private static List<MonthLink> months(Student student, GridPeriod filter, List<Slot> slots) {
        Map<YearMonth, Set<String>> byMonth = new LinkedHashMap<>();
        for (Slot s : slots) {
            byMonth.computeIfAbsent(YearMonth.from(s.lectureDate()), m -> new HashSet<>())
                    .add(StudentAttendanceRepository.key(s.lectureCode()));
        }
        boolean manyYears = PeriodMonths.spansYears(byMonth.keySet());
        String base = path(student, GridPeriod.ALL);
        List<MonthLink> months = new ArrayList<>();
        byMonth.forEach((ym, lectures) -> {
            UriComponentsBuilder src = UriComponentsBuilder.fromPath(base).pathSegment("months", ym.toString());
            months.add(new MonthLink(PeriodMonths.label(ym),
                    PeriodMonths.shortLabel(ym, manyYears), "month-" + ym, ym,
                    filter.appendTo(src), lectures.size()));
        });
        return months;
    }

    // 1 か月分の表：列・行・マス・出席・その月の出席率
    private MonthTable table(TenantContext tenant, Student student, List<Row> rows, MonthLink month,
            List<Slot> allSlots) {
        List<Slot> slots = allSlots.stream().filter(s -> YearMonth.from(s.lectureDate()).equals(month.month()))
                .toList();
        Set<String> slotKeys = new HashSet<>();
        Set<String> lecturesInMonth = new HashSet<>();
        Map<LocalDate, Set<Integer>> columns = new LinkedHashMap<>();
        for (Slot s : slots) {
            slotKeys.add(MonthTable.key(s.lectureCode(), s.lectureDate(), s.periodNo()));
            lecturesInMonth.add(StudentAttendanceRepository.key(s.lectureCode()));
            columns.computeIfAbsent(s.lectureDate(), d -> new TreeSet<>()).add(s.periodNo());
        }
        List<DateColumns> dates = new ArrayList<>();
        columns.forEach((date, periods) -> dates.add(new DateColumns(date,
                new PeriodItem(date, 0, 0, 0).shortDate(), List.copyOf(periods))));
        List<Row> monthRows = rows.stream()
                .filter(r -> lecturesInMonth.contains(StudentAttendanceRepository.key(r.lectureCode())))
                .toList();
        Map<String, String> statusByKey = new HashMap<>();
        for (Cell c : repository.findCells(tenant, student.studentCode(), codes(monthRows),
                month.month().atDay(1), month.month().atEndOfMonth())) {
            statusByKey.put(MonthTable.key(c.lectureCode(), c.lectureDate(), c.periodNo()), c.statusCode());
        }
        // その月の出席率：講義の出席の一覧の「出席率（月）」と同じ数え方（StatusTally。出席の行がない時限は未入力）
        String unrecordedCode = attendances.unrecordedCode(tenant);
        Map<String, List<String>> codesByLecture = new HashMap<>();
        for (Slot s : slots) {
            codesByLecture.computeIfAbsent(StudentAttendanceRepository.key(s.lectureCode()), k -> new ArrayList<>())
                    .add(statusByKey.getOrDefault(MonthTable.key(s.lectureCode(), s.lectureDate(), s.periodNo()),
                            unrecordedCode));
        }
        StatusTally tally = StatusTally.of(attendances.findStatuses(tenant));
        Map<String, StudentItem> monthRates = new HashMap<>();
        codesByLecture.forEach((key, codes) -> monthRates.put(key, tally.count(key, "", codes)));
        return new MonthTable(month, dates, monthRows, slotKeys, statusByKey, monthRates, unrecordedCode);
    }

    private void addStatuses(TenantContext tenant, Model model) {
        List<StatusItem> statuses = attendances.findStatuses(tenant);
        model.addAttribute("statuses", statuses);
        model.addAttribute("statusNames", AttendanceGridController.StatusNames.from(statuses));
    }

    // 学生の出席の一覧のパス（期間の条件を付ける。アプリの中のパス）
    private static String path(Student student, GridPeriod filter) {
        return filter.appendTo(UriComponentsBuilder.fromPath("/students").pathSegment(student.studentCode(),
                "attendances"));
    }
}
