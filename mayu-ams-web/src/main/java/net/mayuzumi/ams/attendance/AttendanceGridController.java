package net.mayuzumi.ams.attendance;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
import net.mayuzumi.ams.lecture.LectureGuard;
import net.mayuzumi.ams.lecture.LecturePeriodRepository;
import net.mayuzumi.ams.lecture.LectureRow;
import net.mayuzumi.ams.lecture.LectureStudentRepository;
import net.mayuzumi.ams.lecture.PeriodItem;
import net.mayuzumi.ams.lecture.PeriodMonths;
import net.mayuzumi.ams.lecture.StudentItem;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.web.NotFoundException;
import net.mayuzumi.ams.web.PeriodInput;
import net.mayuzumi.ams.web.RememberedConditions;

/**
 * 講義の出席の一覧の画面（{@code /lectures/{講義コード}/attendances}、学生が縦、実施日・時限が横）。
 *
 * <p>マスごとに出席区分を選んで、まとめて保存する。表は 1 か月ごとに分けて出す。履修者全員を出し、出席の行がない学生は未入力で出す。
 * 月の表ごとに、その月の出席率と講義全体の出席率を出す（どちらも保存してある出席で数える）。
 * 画面（{@link #grid}）には最初の月の表だけを入れ、ほかの月の表は、スクロールで近づいたときに画面が {@link #month} から受け取って入れる
 * （{@code static/js/attendance-grid.js}。1 つの講義で 4 万を超えるマスがあり、一度に出すと開くのに数十秒かかったため。2026-11-26）。
 * マスは区分の名前を出すボタンで、押すと区分を選ぶメニューを出す（マスごとのプルダウンは、数が多いと画面を作るのが遅いため）。
 * 画面は変えたマスだけを送る（Tomcat の送れる欄の数に上限があるため）。
 * 見出しの「一括」と時限のコピー（「{@code <->}」「{@code -->}」）は、画面の選択を変えるだけで、
 * DB に書き込むのは「出席を保存する」（{@link #save}）だけ。
 * 扱えるのは、その講義を扱える人（{@link LectureGuard}。担当以外の講義を扱える立場と、講義の担当）だけで、ほかは 404。
 *
 * <p>期間（開始日・終了日。出席率リスト・ファイル操作と同じ欄。{@link GridPeriod}）で実施日・時限の列を絞る（2026-12-08。利用者の指示。学生の出席の一覧と同じ）。
 * 月の出席率は、期間の中の時限だけで数え、講義全体の出席率は期間に関係なく講義のすべての時限で数える。
 * 「期間を記憶する」で覚える（{@link RememberedConditions.Menu#LECTURE_ATTENDANCES}。覚えた期間は欄に入れるだけ）。
 */
@Controller
@RequestMapping("/lectures/{lectureCode}/attendances")
class AttendanceGridController {

    /** 入力欄の名前の頭。a_実施日_時限_学籍番号（学籍番号に "_" があってもよいように、最後に置く） */
    private static final String CELL_PARAM = "a_";

    private final AttendanceRepository attendances;
    private final LecturePeriodRepository periods;
    private final LectureStudentRepository students;
    private final LectureGuard guard;
    private final RememberedConditions conditionMemory;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param attendances 出席のリポジトリ
     * @param periods     実施日・時限のリポジトリ
     * @param students    履修者のリポジトリ
     * @param guard       講義を扱えるかの判定
     * @param conditionMemory 条件の記憶（期間の cookie）
     */
    AttendanceGridController(AttendanceRepository attendances, LecturePeriodRepository periods,
            LectureStudentRepository students, LectureGuard guard, RememberedConditions conditionMemory) {
        this.attendances = attendances;
        this.periods = periods;
        this.students = students;
        this.guard = guard;
        this.conditionMemory = conditionMemory;
    }

    /**
     * 出席の一覧の、マスごとの今の出席区分（画面で引く）。
     *
     * @param statusByKey    {@link #key} → 出席区分コード（出席の行があるマスだけ）
     * @param unrecordedCode テナントの未入力の出席区分コード（出席の行がないマスに出す）
     */
    record Grid(Map<String, String> statusByKey, String unrecordedCode) {

        /**
         * マスの今の出席区分を返す。
         *
         * @param studentCode 学籍番号
         * @param period      実施日・時限
         * @return 出席区分コード。出席の行がなければ未入力の区分
         */
        public String statusOf(String studentCode, PeriodItem period) {
            return statusByKey.getOrDefault(key(studentCode, period.lectureDate(), period.periodNo()),
                    unrecordedCode);
        }

        /**
         * マスを引くキーを作る。
         *
         * @param studentCode 学籍番号（大文字・小文字は区別しないので、大文字にして使う）
         * @param lectureDate 実施日
         * @param periodNo    時限
         * @return 「実施日_時限_学籍番号」の形のキー
         */
        static String key(String studentCode, LocalDate lectureDate, int periodNo) {
            return lectureDate + "_" + periodNo + "_" + studentCode.toUpperCase();
        }
    }

    /**
     * マスに出す出席区分の名前を引く。
     *
     * @param byCode 出席区分コード → 区分名（コードは DB のまま、そのまま比べる）
     */
    record StatusNames(Map<String, String> byCode) {

        /**
         * 出席区分の一覧から作る。
         *
         * @param statuses 出席区分
         * @return 区分名を引くもの
         */
        static StatusNames from(List<StatusItem> statuses) {
            Map<String, String> byCode = new HashMap<>();
            for (StatusItem st : statuses) {
                byCode.putIfAbsent(st.statusCode(), st.statusName());
            }
            return new StatusNames(byCode);
        }

        /**
         * 区分名を返す。
         *
         * @param statusCode 出席区分コード
         * @return 区分名。一覧にないコードなら、コードそのもの
         */
        public String nameOf(String statusCode) {
            return byCode.getOrDefault(statusCode, statusCode);
        }
    }

    /**
     * 見出しの日付（同じ日の時限をまとめて 1 つの見出しにする）。
     *
     * @param shortDate 見出しに出す日付（例：「10/5（月）」）
     * @param periods   その日の時限
     */
    record DateGroup(String shortDate, List<PeriodItem> periods) {
    }

    /**
     * 時限を日付ごとにまとめる。
     *
     * @param periods 時限（日付・時限の順に並んでいるもの）
     * @return 日付ごとのまとまり（日付の順）
     */
    static List<DateGroup> groupByDate(List<PeriodItem> periods) {
        Map<LocalDate, List<PeriodItem>> byDate = new LinkedHashMap<>();
        for (PeriodItem p : periods) {
            byDate.computeIfAbsent(p.lectureDate(), d -> new ArrayList<>()).add(p);
        }
        return byDate.values().stream()
                .map(list -> new DateGroup(list.get(0).shortDate(), list))
                .toList();
    }

    /**
     * 出席の一覧の 1 か月分（月ごとに表を分ける）。
     *
     * <p>保存のボタンの右の「11 月」などのリンクは、{@code anchor} を月の表の上の保存のボタンの段の {@code id} にして、
     * 同じページの中で移る（移った先で、その月の保存のボタンが見えるように）。
     *
     * @param label      月の名前（例：「2026 年 10 月」）
     * @param shortLabel 移動のリンクと月の出席率の見出しに出す月の名前（例：「10 月」。月が 2 つ以上の年にまたがるときは「2026/10 月」）
     * @param anchor     月の表の上の保存のボタンの段の {@code id}（例：{@code month-2026-10}）
     * @param dates      その月の日付（日付の順）
     * @param month      月（月の表を受け取る URL {@code …/attendances/months/2026-10} に使う）
     */
    record MonthGroup(String label, String shortLabel, String anchor, List<DateGroup> dates, YearMonth month) {
    }

    /**
     * 時限を月ごと・日付ごとにまとめる。
     *
     * @param periods 時限（日付・時限の順に並んでいるもの）
     * @return 月ごとのまとまり（月の順）
     */
    static List<MonthGroup> groupByMonth(List<PeriodItem> periods) {
        Map<YearMonth, List<PeriodItem>> byMonth = new LinkedHashMap<>();
        for (PeriodItem p : periods) {
            byMonth.computeIfAbsent(YearMonth.from(p.lectureDate()), m -> new ArrayList<>()).add(p);
        }
        // 月が 2 つ以上の年にまたがるときは、短い名前に年を付ける（2026-12-08。利用者の指示）
        boolean manyYears = PeriodMonths.spansYears(byMonth.keySet());
        return byMonth.entrySet().stream()
                .map(e -> new MonthGroup(PeriodMonths.label(e.getKey()), PeriodMonths.shortLabel(e.getKey(), manyYears),
                        anchor(e.getKey()), groupByDate(e.getValue()), e.getKey()))
                .toList();
    }

    // 月の表の上の保存のボタンの段の id（例：month-2026-10）。月ごとの出席率を引くキーにも使う
    private static String anchor(YearMonth month) {
        return "month-" + month;
    }

    /**
     * 学生ごと・月ごとの出席率（出席の一覧の、月の表の「出席率（月）」の列）。
     *
     * @param byKey 「月の {@code anchor}_学籍番号（大文字）」→ その月の出席の集計（その月に時限があって、数えた学生だけ）
     */
    record MonthRates(Map<String, StudentItem> byKey) {

        /**
         * ある学生の、ある月の出席率を返す。
         *
         * @param month       月
         * @param studentCode 学籍番号
         * @return その月の集計（{@link StudentItem#ratePercent()}・{@link StudentItem#rateText()} で出す）。なければ出席すべき時限 0（「－」）
         */
        public StudentItem of(MonthGroup month, String studentCode) {
            return byKey.getOrDefault(key(month.anchor(), studentCode), new StudentItem(studentCode, "", 0, 0));
        }

        private static String key(String anchor, String studentCode) {
            return anchor + "_" + studentCode.toUpperCase();
        }
    }

    /**
     * 学生ごと・月ごとの出席率を数える。
     *
     * <p>講義全体の出席率（{@link LectureStudentRepository#findStudents}）と同じ数え方で、その月の時限だけを数える：
     * 「出席として数える」区分の時限の数 ÷「出席すべき時限に数える」区分の時限の数。出席の行がない時限は未入力の区分として数える。
     *
     * @param periods  講義の時限
     * @param students 履修者
     * @param grid     マスごとの今の（保存してある）出席区分
     * @param statuses 出席区分（集計での扱いのフラグ）
     * @return 学生ごと・月ごとの出席率
     */
    static MonthRates monthRates(List<PeriodItem> periods, List<StudentItem> students, Grid grid,
            List<StatusItem> statuses) {
        StatusTally tally = StatusTally.of(statuses);
        Map<String, StudentItem> byKey = new HashMap<>();
        for (StudentItem s : students) {
            Map<YearMonth, List<String>> codes = new LinkedHashMap<>();
            for (PeriodItem p : periods) {
                codes.computeIfAbsent(YearMonth.from(p.lectureDate()), m -> new ArrayList<>())
                        .add(grid.statusOf(s.studentCode(), p));
            }
            codes.forEach((month, c) -> byKey.put(MonthRates.key(anchor(month), s.studentCode()),
                    tally.count(s.studentCode(), s.studentName(), c)));
        }
        return new MonthRates(byKey);
    }

    /**
     * 出席の一覧を出す（{@code GET /lectures/{講義コード}/attendances}）。
     *
     * <p>月ごとの見出し・保存のボタンの段と、最初の月の表だけを出す。ほかの月の表は、画面が {@link #month} から受け取る。
     * フォームは 1 つなので、どの保存のボタンも、受け取ったすべての月の変えたマスを送る。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード
     * @param params      画面の入力（{@code from}・{@code to}、{@code run}、{@code remember_period}、{@code clear}）
     * @param request     今のリクエスト（条件を覚える）
     * @param response    今のレスポンス（覚えた期間の cookie を付ける）
     * @param model       画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.NotFoundException 講義がないとき、扱えない講義のとき
     */
    @GetMapping
    String grid(CurrentUser user, @PathVariable String lectureCode, @RequestParam Map<String, String> params,
            HttpServletRequest request, HttpServletResponse response, Model model) {
        LectureGuard.LectureAccess access = guard.requireView(user, lectureCode);
        LectureRow lecture = access.lecture();
        // 見るだけの講義では、マスを文字だけにし、一括・コピー・保存の段を出さない
        model.addAttribute("editable", access.editable());
        model.addAttribute("unrecordedMissing", unrecordedMissing(attendances, user.tenant()));
        // 覚えた期間は欄に入れるだけ（一覧は URL の条件で絞る。学生の出席の一覧と同じ）
        RememberedConditions.RateConditions remembered = conditionMemory.conditions(request, response,
                user.tenant(), RememberedConditions.Menu.LECTURE_ATTENDANCES, RememberedConditions.AttrGroup.LECTURE,
                params, values -> Map.of(), PeriodInput::normalized);
        GridPeriod filter = GridPeriod.of(params.containsKey(RememberedConditions.CLEAR) ? Map.of() : params);
        Map<String, String> form = remembered.params();
        model.addAttribute("from", form.get("from"));
        model.addAttribute("to", form.get("to"));
        model.addAttribute("rememberPeriod", remembered.period());
        model.addAttribute("error", filter.error().orElse(null));
        List<PeriodItem> lecturePeriods = periods.findPeriods(user.tenant(), lecture.lectureCode());
        // 「実施日・時限がまだありません」は講義のすべての時限で決め、表は期間の中の時限だけにする（条件が正しくなければ表を出さない）
        model.addAttribute("hasPeriods", !lecturePeriods.isEmpty());
        List<PeriodItem> shown = filter.error().isPresent() ? List.of()
                : lecturePeriods.stream().filter(p -> filter.contains(p.lectureDate())).toList();
        List<MonthGroup> months = groupByMonth(shown);
        model.addAttribute("periods", shown);
        // 表は 1 か月ごとに分け、月の表ごとに「出席を保存する」を出す（フォームは 1 つで、どのボタンもすべての月の変えたマスを送る）
        model.addAttribute("months", months);
        Map<String, String> monthSrc = new HashMap<>();
        for (MonthGroup m : months) {
            monthSrc.put(m.anchor(), filter.appendTo(UriComponentsBuilder.fromPath("/lectures")
                    .pathSegment(lecture.lectureCode(), "attendances", "months", m.month().toString())));
        }
        model.addAttribute("monthSrc", monthSrc);
        model.addAttribute("formAction", path(lecture, filter.error().isPresent() ? GridPeriod.ALL : filter));
        addMonth(user, lecture, months.isEmpty() ? null : months.get(0), shown, model);
        return "lectures/attendances";
    }

    // 講義の出席の一覧のパス（期間の条件を付ける。アプリの中のパス）
    private static String path(LectureRow lecture, GridPeriod filter) {
        return filter.appendTo(UriComponentsBuilder.fromPath("/lectures").pathSegment(lecture.lectureCode(),
                "attendances"));
    }

    /**
     * 出席の一覧の、1 か月分の表を返す（{@code GET /lectures/{講義コード}/attendances/months/{年-月}}）。
     *
     * <p>出席の一覧の画面が、スクロールでその月の表に近づいたときに受け取って入れる（{@code static/js/attendance-grid.js}）。
     * 中身は画面に最初から入れる月の表と同じ（{@code lectures/attendances-month} の {@code table}）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード
     * @param month       月（例：{@code 2026-10}）
     * @param params      期間の条件（URL のもの。覚えた条件は使わない）
     * @param model       画面の値を入れるモデル
     * @return 月の表のテンプレートの名前
     * @throws net.mayuzumi.ams.web.NotFoundException 講義がないとき、扱えない講義のとき、月の形が違うとき、その月に（期間の中の）時限がないとき、
     *                                                   期間が正しくないとき
     */
    @GetMapping("/months/{month}")
    String month(CurrentUser user, @PathVariable String lectureCode, @PathVariable String month,
            @RequestParam Map<String, String> params, Model model) {
        LectureGuard.LectureAccess access = guard.requireView(user, lectureCode);
        LectureRow lecture = access.lecture();
        model.addAttribute("editable", access.editable());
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
        List<PeriodItem> lecturePeriods = periods.findPeriods(user.tenant(), lecture.lectureCode()).stream()
                .filter(p -> filter.contains(p.lectureDate()))
                .toList();
        List<PeriodItem> monthPeriods = lecturePeriods.stream()
                .filter(p -> YearMonth.from(p.lectureDate()).equals(ym))
                .toList();
        if (monthPeriods.isEmpty()) {
            throw new NotFoundException();
        }
        // 月の名前（年を付けるか）は、画面と同じく期間の中の講義のすべての月から決める
        MonthGroup group = groupByMonth(lecturePeriods).stream().filter(m -> m.month().equals(ym)).findFirst()
                .orElseThrow(NotFoundException::new);
        addMonth(user, lecture, group, monthPeriods, model);
        return "lectures/attendances-month :: table";
    }

    // 月の表を作る値をモデルに入れる。出席は、その月の分だけを読む（month が null なら時限がない講義）
    private void addMonth(CurrentUser user, LectureRow lecture, MonthGroup month, List<PeriodItem> somePeriods,
            Model model) {
        model.addAttribute("lecture", lecture);
        List<StatusItem> statuses = attendances.findStatuses(user.tenant());
        model.addAttribute("statuses", statuses);
        model.addAttribute("statusNames", StatusNames.from(statuses));
        List<StudentItem> lectureStudents = students.findStudents(user.tenant(), lecture.lectureCode());
        model.addAttribute("students", lectureStudents);
        model.addAttribute("month", month);
        if (month == null) {
            return;
        }
        List<PeriodItem> monthPeriods = somePeriods.stream()
                .filter(p -> YearMonth.from(p.lectureDate()).equals(month.month()))
                .toList();
        Map<String, String> statusByKey = new HashMap<>();
        for (GridCell c : attendances.findByLectureBetween(user.tenant(), lecture.lectureCode(),
                month.month().atDay(1), month.month().atEndOfMonth())) {
            statusByKey.put(Grid.key(c.studentCode(), c.lectureDate(), c.periodNo()), c.statusCode());
        }
        Grid grid = new Grid(statusByKey, attendances.unrecordedCode(user.tenant()));
        model.addAttribute("grid", grid);
        // 月の表の「出席率（月）」。講義全体の出席率（StudentItem）と並べて出す
        model.addAttribute("monthRates", monthRates(monthPeriods, lectureStudents, grid, statuses));
    }

    // 画面の出席（a_実施日_時限_学籍番号）をマスにする。形の合わない欄は読み飛ばす
    private static List<GridCell> cells(Map<String, String> params) {
        List<GridCell> cells = new ArrayList<>();
        params.forEach((name, value) -> {
            if (!name.startsWith(CELL_PARAM)) {
                return;
            }
            String[] parts = name.split("_", 4);
            if (parts.length != 4 || parts[3].isEmpty()) {
                return;
            }
            try {
                cells.add(new GridCell(parts[3], LocalDate.parse(parts[1]), Integer.parseInt(parts[2]), value));
            } catch (DateTimeParseException | NumberFormatException e) {
                // 画面から送られる形ではないので、読み飛ばす
            }
        });
        return cells;
    }

    /**
     * 出席を保存する（{@code POST /lectures/{講義コード}/attendances}）。
     *
     * <p>入力欄は {@code a_実施日_時限_学籍番号}（画面は変えたマスだけを送る）。形の合わない欄は読み飛ばす。
     * 保存は時限ごとの画面と同じ処理（{@link AttendanceRepository#saveGrid}）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード
     * @param params      すべての入力（{@code a_} で始まる欄と、戻る画面の期間の条件）
     * @param redirect    結果のメッセージを渡す（変えた件数）
     * @return 出席の一覧へのリダイレクト（同じ期間の条件）
     * @throws net.mayuzumi.ams.web.NotFoundException 講義がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、変えられない講義のとき
     */
    @PostMapping
    String save(CurrentUser user, @PathVariable String lectureCode, @RequestParam Map<String, String> params,
            RedirectAttributes redirect) {
        LectureRow lecture = guard.requireEdit(user, lectureCode);
        int changed = attendances.saveGrid(user.tenant(), lecture.lectureCode(), cells(params));
        redirect.addFlashAttribute("message", "出席を保存しました（" + changed + " 件を変更）。");
        GridPeriod filter = GridPeriod.of(params);
        return "redirect:" + path(lecture, filter.error().isPresent() ? GridPeriod.ALL : filter);
    }

    /**
     * 未入力の区分が出席区分に登録されていなければ、一覧の上に出す警告の文を返す（講義・学生の出席の一覧で共通）。
     *
     * <p>出席の行がないマスは、区分名の代わりにコードを出す。保存は変えたマスだけなので、意図しない行はできない。
     *
     * @param attendances 出席のリポジトリ
     * @param tenant      ログインしている人のテナント
     * @return 警告の文。登録されていれば {@code null}
     */
    static String unrecordedMissing(AttendanceRepository attendances, TenantContext tenant) {
        return attendances.unrecordedMissingError(tenant, "出席を入力していないマスの区分を正しく表示できません")
                .orElse(null);
    }
}
