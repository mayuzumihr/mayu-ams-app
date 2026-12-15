package net.mayuzumi.ams.attendance;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import net.mayuzumi.ams.attendance.AttendanceRepository.GridCell;
import net.mayuzumi.ams.lecture.LectureGuard;
import net.mayuzumi.ams.lecture.LecturePeriodRepository.ChangeResult;
import net.mayuzumi.ams.lecture.LecturePeriodRepository;
import net.mayuzumi.ams.lecture.LectureRow;
import net.mayuzumi.ams.lecture.PeriodItem;
import net.mayuzumi.ams.lecture.PeriodMonths;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.LecturePeriodRuleDirectory;
import net.mayuzumi.ams.web.BulkDelete;
import net.mayuzumi.ams.web.NotFoundException;

/**
 * 講義の実施日・時限と、その時限の出席の画面（{@code /lectures/{講義コード}/periods}）。
 *
 * <p>扱えるのは、その講義を扱える人（{@link LectureGuard}。担当以外の講義を扱える立場と、講義の担当）だけで、ほかは 404。
 * 時限ごとの出席の画面では、出席の保存、同じ日のほかの時限への「コピーして保存」（{@link AttendanceCopy}）、前後の時限の画面への移動、
 * 実施日・時限の変更と削除ができる。講義の詳細の一覧は 1 か月ごとなので、追加・まとめての削除のあとは、その月の一覧に戻す（{@link PeriodMonths}）。
 * 時限の番号は 1〜テナントの時限の最大番号（{@code t_tenants.lecture_period_max_value}）。入力欄には {@code max} を付けず
 * （ブラウザーが送信を止め、理由が画面に残らないため）、サーバーで確かめて理由を赤字で出す。
 */
@Controller
@RequestMapping("/lectures/{lectureCode}/periods")
class PeriodController {

    /** 実施日・時限を追加・変更できなかった理由（画面には赤字で出す、追加・変更できたときは message） */
    private static final String PERIOD_ERROR = "periodError";

    /** 講義の詳細の「実施日・時限」の一覧に出す月（{@code 2026-10} の形）の、URL とフォームの名前 */
    private static final String MONTH_PARAM = "pm";

    /** 出席の入力欄の名前の頭（後ろに学籍番号が付く） */
    private static final String STATUS_PARAM = "status_";

    private final LecturePeriodRepository periods;
    private final AttendanceRepository attendances;
    private final LectureGuard guard;
    private final LecturePeriodRuleDirectory periodRules;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param periods     実施日・時限のリポジトリ
     * @param attendances 出席のリポジトリ
     * @param guard       講義を扱えるかの判定
     * @param periodRules 時限の最大番号を読む部品
     */
    PeriodController(LecturePeriodRepository periods, AttendanceRepository attendances, LectureGuard guard,
            LecturePeriodRuleDirectory periodRules) {
        this.periods = periods;
        this.attendances = attendances;
        this.guard = guard;
        this.periodRules = periodRules;
    }

    /**
     * 実施日・時限を追加する（{@code POST /lectures/{講義コード}/periods}、講義の詳細の画面から）。
     *
     * <p>{@code periodNo} 限から {@code periodCount} コマ続けて追加する（例：5 限・4 コマなら 5〜8 限）。
     * 最後の時限がテナントの時限の最大番号を超えるときと、範囲の中に 1 つでもすでにある時限があるときは、
     * 1 つも追加せず、理由を「実施日・時限」の見出しの下に赤字で出す（フラッシュの {@code periodError}）。
     * コマ数は「時限の最大番号 − 最初の時限 + 1」までで、引き算で比べる
     * （足し算で比べると、とても大きいコマ数で数があふれてチェックを通り、追加していないのに「追加しました」と出る）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（URL）
     * @param lectureDate 実施日
     * @param periodNo    最初の時限
     * @param periodCount コマ数（省略すると 1。1〜時限の最大番号 − 最初の時限 + 1）
     * @param redirect    結果のメッセージを渡す
     * @return 講義の詳細へのリダイレクト（追加した月の一覧を出す）
     * @throws NotFoundException 講義がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、変えられない講義のとき
     */
    @PostMapping
    String add(CurrentUser user, @PathVariable String lectureCode,
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate lectureDate, @RequestParam int periodNo,
            @RequestParam(defaultValue = "1") int periodCount, RedirectAttributes redirect) {
        guard.requireEdit(user, lectureCode);
        int max = periodRules.maxPeriodNo(user.tenant());
        if (!validPeriodNo(periodNo, max)) {
            redirect.addFlashAttribute(PERIOD_ERROR, periodNoError(max) + "追加していません。");
            return "redirect:/lectures/{lectureCode}";
        }
        // 足し算にすると、とても大きいコマ数であふれてチェックを通るので、引き算で比べる（periodNo は 1〜max）
        if (periodCount < 1 || periodCount > max - periodNo + 1) {
            redirect.addFlashAttribute(PERIOD_ERROR, "コマ数は、最後の時限が " + max + " 限までになるように入力してください（"
                    + periodNo + " 限からなら 1〜" + (max - periodNo + 1) + "）。追加していません。");
            return "redirect:/lectures/{lectureCode}";
        }
        // 時限を足すと履修者全員の未入力の行を作るので、未入力の区分が登録されていなければ止める
        Optional<String> missing = attendances.unrecordedMissingError(user.tenant(), "時限を追加していません");
        if (missing.isPresent()) {
            redirect.addFlashAttribute(PERIOD_ERROR, missing.get());
            return "redirect:/lectures/{lectureCode}";
        }
        List<Integer> existing = periods.addRange(user.tenant(), lectureCode, lectureDate, periodNo, periodCount);
        // 講義の詳細の一覧は 1 か月ごとなので、追加した月を出す
        redirect.addAttribute(MONTH_PARAM, YearMonth.from(lectureDate).toString());
        String range = periodCount == 1 ? label(lectureDate, periodNo)
                : lectureDate + " " + periodNo + "〜" + (periodNo + periodCount - 1) + " 限";
        if (!existing.isEmpty()) {
            redirect.addFlashAttribute(PERIOD_ERROR, periodCount == 1 ? range + " はすでにあります。"
                    : lectureDate + " " + existing.stream().map(String::valueOf).collect(Collectors.joining("・"))
                            + " 限 はすでにあるため、" + range + " は 1 つも追加しませんでした。");
            return "redirect:/lectures/{lectureCode}";
        }
        redirect.addFlashAttribute("message",
                periodCount == 1 ? range + " を追加しました。" : range + "（" + periodCount + " コマ）を追加しました。");
        return "redirect:/lectures/{lectureCode}";
    }

    /**
     * 時限ごとの出席の入力の画面を出す（{@code GET /lectures/{講義コード}/periods/{実施日}/{時限}}）。
     *
     * <p>履修者全員を出し、出席の行がない学生は未入力で出す。見出しの下の「← 前の時限」「次の時限 →」で、講義の前後の時限の画面に移る。
     *「この出席を保存する」は表の上と下の 2 か所に出す（同じフォーム）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（URL）
     * @param lectureDate 実施日（URL。2026-10-05 の形）
     * @param periodNo    時限（URL）
     * @param model       画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws NotFoundException 講義か時限がないとき、扱えない講義のとき
     */
    @GetMapping("/{lectureDate}/{periodNo}")
    String sheet(CurrentUser user, @PathVariable String lectureCode,
            @PathVariable @DateTimeFormat(iso = ISO.DATE) LocalDate lectureDate, @PathVariable int periodNo,
            Model model) {
        LectureGuard.LectureAccess access = guard.requireView(user, lectureCode);
        LectureRow lecture = access.lecture();
        requirePeriod(user, lectureCode, lectureDate, periodNo);
        model.addAttribute("lecture", lecture);
        // 見るだけの講義では、出席区分を文字だけにし、「全員を〇〇にする」・コピー・保存・時限の変更と削除を出さない
        model.addAttribute("editable", access.editable());
        model.addAttribute("lectureDate", lectureDate);
        model.addAttribute("periodNo", periodNo);
        model.addAttribute("periodLabel", label(lectureDate, periodNo));
        List<AttendanceRepository.StatusItem> statuses = attendances.findStatuses(user.tenant());
        model.addAttribute("statuses", statuses);
        // 見るだけの講義の区分名（出席の一覧と同じ引き方）
        model.addAttribute("statusNames", AttendanceGridController.StatusNames.from(statuses));
        model.addAttribute("rows", attendances.findSheet(user.tenant(), lectureCode, lectureDate, periodNo));
        // 未入力の区分が登録されていなければ、出席の行がない学生はプルダウンで正しく出せない（ブラウザーが先頭の区分を選ぶ）ので知らせる。
        // 保存は止めない（保存すると、その学生は表示されている区分で保存される）
        model.addAttribute("unrecordedMissing", attendances.unrecordedMissingError(user.tenant(),
                "出席を入力していない学生の区分を正しく表示できません").map(m -> access.editable()
                        ? m + "このまま保存すると、出席を入力していない学生は、表示されている区分で保存されます。" : m)
                .orElse(null));
        List<PeriodItem> all = periods.findPeriods(user.tenant(), lectureCode);
        // 「← 前の時限」「次の時限 →」：講義の時限を実施日・時限の順に並べたときの、前と後ろの時限（日付をまたぐ。なければ null）
        int index = IntStream.range(0, all.size())
                .filter(i -> all.get(i).lectureDate().equals(lectureDate) && all.get(i).periodNo() == periodNo)
                .findFirst().orElse(-1);
        model.addAttribute("previousPeriod", index > 0 ? all.get(index - 1) : null);
        model.addAttribute("nextPeriod", index >= 0 && index < all.size() - 1 ? all.get(index + 1) : null);
        // 「← 講義」で戻る講義の詳細には、この時限の月の一覧を出す
        model.addAttribute("periodMonth", YearMonth.from(lectureDate).toString());
        // コピー先にできる、同じ日のほかの時限と、この時限より後の時限があるか（「これ以降の時限にコピー」）
        List<Integer> sameDay = all.stream().filter(p -> p.lectureDate().equals(lectureDate)).map(PeriodItem::periodNo).sorted().toList();
        model.addAttribute("sameDayPeriods", sameDay.stream().filter(no -> no != periodNo).toList());
        model.addAttribute("hasLaterPeriods", sameDay.stream().anyMatch(no -> no > periodNo));
        return "lectures/attendance";
    }

    /**
     * 時限の出席を保存し、同じ日のほかの時限にもコピーする（コピーして保存。{@code POST /lectures/{講義コード}/periods/{実施日}/{時限}/copy}）。
     *
     * <p>画面の出席（{@code status_学籍番号}。「この出席を保存する」と同じ欄）をこの時限に保存してから、この時限の出席を、
     * コピー先にコピー元と同じになるように上書きする（{@link AttendanceRepository#saveAndCopy}。1 つのトランザクション）。
     * コピー先は、{@code scope} が空なら選んだ時限、{@code all} なら同じ日のほかのすべての時限、{@code after} ならこの時限より後の時限
     * （{@code AttendanceCopy.run}）。コピーできないとき（コピー先がないなど）も、画面の出席は保存する。
     * 実施日は URL のものだけを使い、コピー先は時限の番号だけを受け取るので、ほかの日付の出席は変わらない。
     * 実行してよいかは、画面のダイアログで確かめる。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（URL）
     * @param lectureDate 実施日（URL。コピー元とコピー先で同じ）
     * @param periodNo    コピー元の時限（URL）
     * @param targets     コピー先の時限（選んでいなければ {@code null}。{@code scope} があれば使わない）
     * @param scope       コピー先の決め方（空・{@code all}・{@code after}）
     * @param params      すべての入力（{@code status_} で始まる欄を読む）
     * @param redirect    結果のメッセージを渡す
     * @return 時限ごとの画面へのリダイレクト
     * @throws NotFoundException 講義か時限がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、変えられない講義のとき
     */
    @PostMapping("/{lectureDate}/{periodNo}/copy")
    String copy(CurrentUser user, @PathVariable String lectureCode,
            @PathVariable @DateTimeFormat(iso = ISO.DATE) LocalDate lectureDate, @PathVariable int periodNo,
            @RequestParam(required = false) List<Integer> targets, @RequestParam(defaultValue = "") String scope,
            @RequestParam Map<String, String> params, RedirectAttributes redirect) {
        LectureRow lecture = guard.requireEdit(user, lectureCode);
        requirePeriod(user, lectureCode, lectureDate, periodNo);
        AttendanceCopy.run(attendances, user.tenant(), lecture.lectureCode(), cells(params, lectureDate, periodNo),
                lectureDate, periodNo, scope, targets, sameDayNos(user, lecture.lectureCode(), lectureDate), redirect);
        return "redirect:/lectures/{lectureCode}/periods/{lectureDate}/{periodNo}";
    }

    /**
     * 時限の出席を保存する（{@code POST /lectures/{講義コード}/periods/{実施日}/{時限}}）。
     *
     * <p>入力欄は {@code status_学籍番号}。保存は一覧の画面と同じ処理（{@link AttendanceRepository#saveGrid}）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（URL）
     * @param lectureDate 実施日（URL。2026-10-05 の形）
     * @param periodNo    時限（URL）
     * @param params      すべての入力（{@code status_} で始まる欄を読む）
     * @param redirect    結果のメッセージを渡す（変わった人数）
     * @return この時限の画面へのリダイレクト
     * @throws NotFoundException 講義がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、変えられない講義のとき
     */
    @PostMapping("/{lectureDate}/{periodNo}")
    String save(CurrentUser user, @PathVariable String lectureCode,
            @PathVariable @DateTimeFormat(iso = ISO.DATE) LocalDate lectureDate, @PathVariable int periodNo,
            @RequestParam Map<String, String> params, RedirectAttributes redirect) {
        guard.requireEdit(user, lectureCode);
        requirePeriod(user, lectureCode, lectureDate, periodNo);
        int changed = attendances.saveGrid(user.tenant(), lectureCode, cells(params, lectureDate, periodNo));
        redirect.addFlashAttribute("message", "出席を保存しました（" + changed + " 名を変更）。");
        return "redirect:/lectures/{lectureCode}/periods/{lectureDate}/{periodNo}";
    }

    /**
     * 実施日・時限を変える（{@code POST /lectures/{講義コード}/periods/{実施日}/{時限}/edit}）。入力済みの出席も移す。
     *
     * <p>新しい時限が時限の最大番号を超えるときと、すでにある時限のときは変えず、理由を変更の欄の上に赤字で出す。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（URL）
     * @param lectureDate 実施日（URL。2026-10-05 の形）
     * @param periodNo    時限（URL）
     * @param newDate     新しい実施日
     * @param newPeriodNo 新しい時限
     * @param redirect    結果のメッセージを渡す
     * @return 変えたら新しい時限の画面、変えなければもとの時限の画面へのリダイレクト
     * @throws NotFoundException 講義か時限がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、変えられない講義のとき
     */
    @PostMapping("/{lectureDate}/{periodNo}/edit")
    String change(CurrentUser user, @PathVariable String lectureCode,
            @PathVariable @DateTimeFormat(iso = ISO.DATE) LocalDate lectureDate, @PathVariable int periodNo,
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate newDate, @RequestParam int newPeriodNo,
            RedirectAttributes redirect) {
        guard.requireEdit(user, lectureCode);
        int max = periodRules.maxPeriodNo(user.tenant());
        if (!validPeriodNo(newPeriodNo, max)) {
            redirect.addFlashAttribute(PERIOD_ERROR, periodNoError(max) + "変更していません。");
            return "redirect:/lectures/{lectureCode}/periods/{lectureDate}/{periodNo}";
        }
        ChangeResult result = periods.change(user.tenant(), lectureCode, lectureDate, periodNo, newDate, newPeriodNo);
        return switch (result) {
            case NOT_FOUND -> throw new NotFoundException();
            case DUPLICATE -> {
                redirect.addFlashAttribute(PERIOD_ERROR, label(newDate, newPeriodNo) + " はすでにあります。");
                yield "redirect:/lectures/{lectureCode}/periods/{lectureDate}/{periodNo}";
            }
            case CHANGED -> {
                redirect.addFlashAttribute("message", label(newDate, newPeriodNo) + " に変更しました。");
                // 変更後の時限の画面へ（講義コードはこのテナントで確かめた値、日付と時限は数字だけ）
                yield "redirect:/lectures/{lectureCode}/periods/" + newDate + "/" + newPeriodNo;
            }
        };
    }

    /**
     * 時限を削除する（{@code POST /lectures/{講義コード}/periods/{実施日}/{時限}/delete}、その時限の出席もいっしょに削除する）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（URL）
     * @param lectureDate 実施日（URL。2026-10-05 の形）
     * @param periodNo    時限（URL）
     * @param redirect    結果のメッセージを渡す
     * @return 講義の詳細へのリダイレクト
     * @throws NotFoundException 講義がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、変えられない講義のとき
     */
    @PostMapping("/{lectureDate}/{periodNo}/delete")
    String remove(CurrentUser user, @PathVariable String lectureCode,
            @PathVariable @DateTimeFormat(iso = ISO.DATE) LocalDate lectureDate, @PathVariable int periodNo,
            RedirectAttributes redirect) {
        guard.requireEdit(user, lectureCode);
        String message = periods.remove(user.tenant(), lectureCode, lectureDate, periodNo)
                ? label(lectureDate, periodNo) + " を削除しました。"
                : label(lectureDate, periodNo) + " はありません。";
        redirect.addFlashAttribute("message", message);
        return "redirect:/lectures/{lectureCode}";
    }

    /**
     * 講義の詳細の一覧のチェックボックスで選んだ実施日・時限を、まとめて削除する
     * （{@code POST /lectures/{講義コード}/periods/selected/delete}、その時限の出席もいっしょに削除する）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（URL）
     * @param selected    選んだ時限（「実施日:時限」の形。例：2026-10-01:3。何も選ばなければ {@code null}）
     * @param periodMonth 一覧に出していた月（{@code pm}。削除のあとも同じ月の一覧に戻す）
     * @param redirect    結果のメッセージを渡す
     * @return 講義の詳細へのリダイレクト
     * @throws NotFoundException 講義がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、変えられない講義のとき
     */
    @PostMapping("/selected/delete")
    String removeSelected(CurrentUser user, @PathVariable String lectureCode,
            @RequestParam(name = "periods", required = false) List<String> selected,
            @RequestParam(name = MONTH_PARAM, required = false) String periodMonth, RedirectAttributes redirect) {
        guard.requireEdit(user, lectureCode);
        YearMonth month = PeriodMonths.parse(periodMonth);
        if (month != null) {
            redirect.addAttribute(MONTH_PARAM, month.toString());
        }
        List<String> values = BulkDelete.selected(selected);
        if (values.isEmpty()) {
            redirect.addFlashAttribute("message", "削除する実施日・時限を選んでください。");
            return "redirect:/lectures/{lectureCode}";
        }
        BulkDelete result = new BulkDelete();
        for (String value : values) {
            String[] parts = value.split(":", -1);
            LocalDate date;
            int no;
            try {
                if (parts.length != 2) {
                    throw new IllegalArgumentException();
                }
                date = LocalDate.parse(parts[0]);
                no = Integer.parseInt(parts[1]);
            } catch (RuntimeException e) {
                // 画面からは来ない形なので、何もしない
                continue;
            }
            if (periods.remove(user.tenant(), lectureCode, date, no)) {
                result.removed();
            } else {
                result.skip(label(date, no), "ありません。");
            }
        }
        redirect.addFlashAttribute("message", result.message(result.removedCount() + " 件の実施日・時限を削除しました。"));
        return "redirect:/lectures/{lectureCode}";
    }

    // 画面の出席（status_学籍番号）を、この時限のマスにする
    private static List<GridCell> cells(Map<String, String> params, LocalDate lectureDate, int periodNo) {
        List<GridCell> cells = new ArrayList<>();
        params.forEach((name, value) -> {
            if (name.startsWith(STATUS_PARAM)) {
                cells.add(new GridCell(name.substring(STATUS_PARAM.length()), lectureDate, periodNo, value));
            }
        });
        return cells;
    }

    // 講義の、この実施日の時限（小さい順）
    private List<Integer> sameDayNos(CurrentUser user, String lectureCode, LocalDate lectureDate) {
        return periods.findPeriods(user.tenant(), lectureCode).stream()
                .filter(p -> p.lectureDate().equals(lectureDate))
                .map(PeriodItem::periodNo)
                .sorted()
                .toList();
    }

    private void requirePeriod(CurrentUser user, String lectureCode, LocalDate lectureDate, int periodNo) {
        if (!periods.exists(user.tenant(), lectureCode, lectureDate, periodNo)) {
            throw new NotFoundException();
        }
    }

    // 時限は 1 からテナントの時限の最大番号まで
    private static boolean validPeriodNo(int periodNo, int max) {
        return periodNo >= 1 && periodNo <= max;
    }

    private static String periodNoError(int max) {
        return "時限は 1〜" + max + " で入力してください（" + max + " 限までです）。";
    }

    private static String label(LocalDate lectureDate, int periodNo) {
        return lectureDate + " " + periodNo + " 限";
    }
}
