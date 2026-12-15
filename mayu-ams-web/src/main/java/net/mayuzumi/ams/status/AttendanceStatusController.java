package net.mayuzumi.ams.status;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import net.mayuzumi.ams.status.AttendanceStatusRepository.StatusRow;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Permission;
import net.mayuzumi.ams.web.BulkDelete;
import net.mayuzumi.ams.web.FormText;
import net.mayuzumi.ams.web.NotFoundException;

/**
 * 出席区分の設定の画面（{@code /settings/attendance-statuses}）。
 *
 * <p>扱えるのは設定を扱える立場（{@link Permission#SETTINGS_MANAGE}）だけで、ほかは 403。
 * 出席率は、「出席として数える」区分の時限の数 ÷「出席すべき時限に数える」区分の時限の数で計算する（区分は名前でなくフラグで決める）。
 * 結果のメッセージは、リダイレクトのあとの画面の上に出す（フラッシュの {@code message}。
 * 追加・変更で保存しなかったときの理由は、赤字のフラッシュの {@code error}）。
 */
@Controller
@RequestMapping("/settings/attendance-statuses")
class AttendanceStatusController {

    private static final Pattern STATUS_CODE = Pattern.compile("[A-Za-z0-9_-]{3}");
    private static final int NAME_MAX = 20;
    private static final int ORDER_MAX = 255;

    private final AttendanceStatusRepository statuses;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param statuses 出席区分のリポジトリ
     */
    AttendanceStatusController(AttendanceStatusRepository statuses) {
        this.statuses = statuses;
    }

    /**
     * 出席区分の一覧と追加の欄を出す（{@code GET /settings/attendance-statuses}）。
     *
     * @param user  ログインしている人
     * @param model 画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     */
    @GetMapping
    String list(CurrentUser user, Model model) {
        user.require(Permission.SETTINGS_MANAGE);
        List<StatusRow> rows = statuses.findAll(user.tenant());
        model.addAttribute("statuses", rows);
        // 画面は == で比べるので、登録されている区分の形にそろえる（設定と大文字・小文字だけが違っても同じ区分）
        String setting = statuses.unrecordedCode(user.tenant());
        Optional<String> registered = rows.stream().map(StatusRow::statusCode).filter(setting::equalsIgnoreCase)
                .findFirst();
        String unrecorded = registered.orElse(setting);
        if (registered.isEmpty()) {
            model.addAttribute("unrecordedMissing", "未入力の出席区分（" + setting + "）が登録されていません。"
                    + "時限の追加など、未入力の出席を作る操作ができません。コード " + setting + " の出席区分を追加してください。");
        }
        model.addAttribute("unrecorded", unrecorded);
        model.addAttribute("unrecordedLocked", unrecordedLocked(unrecorded));
        model.addAttribute("palette", StatusColors.PALETTE);
        return "settings/attendance-statuses";
    }

    /**
     * 出席区分を追加する（{@code POST /settings/attendance-statuses}）。
     *
     * @param user               ログインしている人
     * @param statusCode         出席区分コード（全角は半角にし、半角英数字と - _ の 3 文字）
     * @param statusName         名前（{@value #NAME_MAX} 文字まで）
     * @param countsAsRequired   出席すべき時限に数えるか
     * @param countsAsAttended   出席として数えるか
     * @param countsAsAbsent     欠席として数えるか
     * @param countsAsLate       遅刻として数えるか
     * @param countsAsEarly      早退として数えるか
     * @param countsAsUnrecorded 未入力として数えるか
     * @param displayColor       表示色（{@code #RRGGBB}。ない・空なら色なし）
     * @param noColor            「色なし」にチェックがあるか（あれば表示色は使わない）
     * @param displayOrder       表示順（0〜{@value #ORDER_MAX}）
     * @param redirect           結果のメッセージを渡す
     * @return 一覧へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     */
    @PostMapping
    String create(CurrentUser user, @RequestParam String statusCode, @RequestParam String statusName,
            @RequestParam(defaultValue = "false") boolean countsAsRequired,
            @RequestParam(defaultValue = "false") boolean countsAsAttended,
            @RequestParam(defaultValue = "false") boolean countsAsAbsent,
            @RequestParam(defaultValue = "false") boolean countsAsLate,
            @RequestParam(defaultValue = "false") boolean countsAsEarly,
            @RequestParam(defaultValue = "false") boolean countsAsUnrecorded,
            @RequestParam(required = false) String displayColor, @RequestParam(defaultValue = "false") boolean noColor,
            @RequestParam String displayOrder, RedirectAttributes redirect) {
        user.require(Permission.SETTINGS_MANAGE);
        String code = FormText.code(statusCode);
        Optional<String> error = STATUS_CODE.matcher(code).matches()
                ? validate(statusName, displayColor, noColor, displayOrder)
                : Optional.of("出席区分コードは半角英数字と - _ の 3 文字で入力してください。");
        StatusFlags flags = new StatusFlags(countsAsRequired, countsAsAttended, countsAsAbsent, countsAsLate,
                countsAsEarly, countsAsUnrecorded);
        error = error.or(() -> exclusiveError(flags));
        if (error.isEmpty()) {
            StatusRow status = new StatusRow(code, FormText.clean(statusName), flags, color(displayColor, noColor),
                    Integer.parseInt(displayOrder.strip()), 0);
            if (!statuses.insert(user.tenant(), status)) {
                error = Optional.of("出席区分コード " + code + " はすでにあります。");
            }
        }
        flash(redirect, error, code + " を追加しました。");
        return "redirect:/settings/attendance-statuses";
    }

    /**
     * 出席区分の名前・集計での扱い・表示色・表示順を変える（{@code POST /settings/attendance-statuses/{出席区分コード}}）。
     *
     * @param user               ログインしている人
     * @param statusCode         出席区分コード（URL。変えられない）
     * @param statusName         名前（{@value #NAME_MAX} 文字まで）
     * @param countsAsRequired   出席すべき時限に数えるか
     * @param countsAsAttended   出席として数えるか
     * @param countsAsAbsent     欠席として数えるか
     * @param countsAsLate       遅刻として数えるか
     * @param countsAsEarly      早退として数えるか
     * @param countsAsUnrecorded 未入力として数えるか
     * @param displayColor       表示色（{@code #RRGGBB}。ない・空なら色なし）
     * @param noColor            「色なし」にチェックがあるか（あれば表示色は使わない）
     * @param displayOrder       表示順（0〜{@value #ORDER_MAX}）
     * @param redirect           結果のメッセージを渡す
     * @return 一覧へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     * @throws NotFoundException その出席区分がないとき
     */
    @PostMapping("/{statusCode}")
    String update(CurrentUser user, @PathVariable String statusCode, @RequestParam String statusName,
            @RequestParam(defaultValue = "false") boolean countsAsRequired,
            @RequestParam(defaultValue = "false") boolean countsAsAttended,
            @RequestParam(defaultValue = "false") boolean countsAsAbsent,
            @RequestParam(defaultValue = "false") boolean countsAsLate,
            @RequestParam(defaultValue = "false") boolean countsAsEarly,
            @RequestParam(defaultValue = "false") boolean countsAsUnrecorded,
            @RequestParam(required = false) String displayColor, @RequestParam(defaultValue = "false") boolean noColor,
            @RequestParam String displayOrder, RedirectAttributes redirect) {
        user.require(Permission.SETTINGS_MANAGE);
        Optional<String> error = validate(statusName, displayColor, noColor, displayOrder);
        StatusFlags flags = new StatusFlags(countsAsRequired, countsAsAttended, countsAsAbsent, countsAsLate,
                countsAsEarly, countsAsUnrecorded);
        error = error.or(() -> exclusiveError(flags));
        // テナントの未入力の区分の「未入力として数える」は外せない（未入力かどうかは登録されているコードで比べる）
        if (error.isEmpty() && !countsAsUnrecorded && statuses.isUnrecorded(user.tenant(), statusCode)) {
            error = Optional.of(unrecordedLocked(statuses.unrecordedCode(user.tenant())));
        }
        if (error.isEmpty()) {
            StatusRow status = new StatusRow(statusCode, FormText.clean(statusName), flags, color(displayColor, noColor),
                    Integer.parseInt(displayOrder.strip()), 0);
            if (!statuses.update(user.tenant(), status)) {
                throw new NotFoundException();
            }
        }
        flash(redirect, error, statusCode + " を変更しました。");
        return "redirect:/settings/attendance-statuses";
    }

    /**
     * 一覧のチェックボックスで選んだ出席区分を、まとめて削除する（{@code POST /settings/attendance-statuses/selected/delete}）。
     *
     * <p>未入力の区分と、出席で使っている区分は削除せず、理由をメッセージに出す。
     *
     * @param user     ログインしている人
     * @param selected 選んだ出席区分コード（何も選ばなければ {@code null}）
     * @param redirect 結果のメッセージを渡す
     * @return 一覧へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 設定を扱えない立場のとき
     */
    @PostMapping("/selected/delete")
    String remove(CurrentUser user, @RequestParam(name = "statusCodes", required = false) List<String> selected,
            RedirectAttributes redirect) {
        user.require(Permission.SETTINGS_MANAGE);
        List<String> codes = BulkDelete.selected(selected);
        if (codes.isEmpty()) {
            redirect.addFlashAttribute("message", "削除する出席区分を選んでください。");
            return "redirect:/settings/attendance-statuses";
        }
        BulkDelete result = new BulkDelete();
        for (String code : codes) {
            switch (statuses.remove(user.tenant(), code)) {
                case REMOVED -> result.removed();
                case NOT_FOUND -> result.skip(code, "ありません。");
                case IN_USE -> result.skip(code, "未入力の区分か、出席で使っているため、削除できませんでした。");
            }
        }
        redirect.addFlashAttribute("message", result.message(result.removedCount() + " 件の出席区分を削除しました。"));
        return "redirect:/settings/attendance-statuses";
    }

    // 追加・変更の結果：保存しなかったときは理由を赤字（error）、保存したときは done を message に
    private static void flash(RedirectAttributes redirect, Optional<String> error, String done) {
        error.ifPresentOrElse(e -> redirect.addFlashAttribute("error", e),
                () -> redirect.addFlashAttribute("message", done));
    }

    // 両方には付けられないフラグの組（出席と欠席、遅刻と早退）。画面では attendance-statuses.js が片方を外す
    private static Optional<String> exclusiveError(StatusFlags flags) {
        if (flags.countsAsAttended() && flags.countsAsAbsent()) {
            return Optional.of("「出席として数える」と「欠席として数える」は、どちらか一方だけにチェックを入れてください。");
        }
        if (flags.countsAsLate() && flags.countsAsEarly()) {
            return Optional.of("「遅刻として数える」と「早退として数える」は、どちらか一方だけにチェックを入れてください。");
        }
        return Optional.empty();
    }

    private static Optional<String> validate(String statusName, String displayColor, boolean noColor,
            String displayOrder) {
        if (!FormText.required(FormText.clean(statusName), NAME_MAX)) {
            return Optional.of("出席区分名を入力してください（" + NAME_MAX + " 文字まで）。");
        }
        if (hasColor(displayColor, noColor) && StatusColors.normalize(displayColor).isEmpty()) {
            return Optional.of("表示色は #RRGGBB の形（例：#D9F2DC）で選んでください。");
        }
        try {
            int order = Integer.parseInt(displayOrder.strip());
            if (order < 0 || order > ORDER_MAX) {
                return Optional.of("表示順は 0〜" + ORDER_MAX + " で入力してください。");
            }
        } catch (NumberFormatException e) {
            return Optional.of("表示順は 0〜" + ORDER_MAX + " で入力してください。");
        }
        return Optional.empty();
    }

    // 「色なし」にチェックがなく、色の欄に値があるとき（色の欄は「色なし」のときスクリプトで止めるので、送られないこともある）
    private static boolean hasColor(String displayColor, boolean noColor) {
        return !noColor && displayColor != null && !displayColor.isBlank();
    }

    // 保存する表示色（色なしは null）。形は validate で確かめたあとに呼ぶ
    private static String color(String displayColor, boolean noColor) {
        return hasColor(displayColor, noColor) ? StatusColors.normalize(displayColor).orElseThrow() : null;
    }

    // 未入力の区分の「未入力として数える」を外して送られたときの文（画面のスクリプトも同じ文を同じ場所に赤字で出す）
    private static String unrecordedLocked(String unrecordedCode) {
        return "未入力（" + unrecordedCode + "）の「未入力として数える」は外せません。";
    }
}
