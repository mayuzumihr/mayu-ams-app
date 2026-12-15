package net.mayuzumi.ams.bulk;

import java.io.IOException;
import java.util.List;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletResponse;
import net.mayuzumi.ams.attendance.AttendanceFileUploadFlow;
import net.mayuzumi.ams.attendance.UploadScreen;
import net.mayuzumi.ams.tenant.CodeRuleDirectory;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Permission;
import net.mayuzumi.ams.tenant.TenantCalendar;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.web.CsvUpload;

/**
 * ファイル操作の出席の一括アップロード（{@code /bulk/attendances/upload}）。
 *
 * <p>流れは「ファイルの選択 → 内容の確認 → 登録 → 結果」。DB に書くのは「登録」だけで、ファイルの文字は内容の確認の画面の hidden の欄で持つ
 * （セッションには入れない）。結果の画面では、登録しなかった講義の行を CSV でダウンロードできる（中身は結果の画面の hidden の欄で持ち、
 * ボタンで送り返す。DB・セッションに置かない）。画面の流れは {@link AttendanceFileUploadFlow}（学生の詳細からのアップロードと共通）。
 *
 * <p>使えるのは、担当の講義の出席を変えられる人（権限レベル 1〜5）。ほかは 403。
 */
@Controller
@RequestMapping("/bulk/attendances/upload")
class BulkAttendanceController {

    private static final String BASE = "/bulk/attendances/upload";

    /** 画面の見出しと行き先（学生の詳細からのアップロードと同じ画面を使う。結果の画面からは、ファイルの選択の画面に戻る）。 */
    private static final UploadScreen SCREEN = new UploadScreen("出席の一括アップロード", BASE, "/bulk", "← ファイル操作",
            BASE, "← 出席の一括アップロード", null, true);

    private final AttendanceFileUploadFlow flow;
    private final CodeRuleDirectory codeRules;
    private final TenantCalendar calendar;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param flow      画面の流れ（学生の詳細からのアップロードと共通）
     * @param codeRules 講義コード・学籍番号のルール（テンプレートの見本）
     * @param calendar  今日の日付（テンプレートの見本、DB の日付）
     */
    BulkAttendanceController(AttendanceFileUploadFlow flow, CodeRuleDirectory codeRules, TenantCalendar calendar) {
        this.flow = flow;
        this.codeRules = codeRules;
        this.calendar = calendar;
    }

    /**
     * 画面の見出しと行き先（どの画面にも入れる）。
     *
     * @return ファイル操作の一括アップロードの画面
     */
    @ModelAttribute("screen")
    UploadScreen screen() {
        return SCREEN;
    }

    /**
     * ファイルの選択の画面を出す（{@code GET /bulk/attendances/upload}）。
     *
     * @param user  ログインしている人
     * @param model 画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @GetMapping
    String form(CurrentUser user, Model model) {
        user.require(Permission.OWN_LECTURES_EDIT);
        return flow.showForm(model);
    }

    /**
     * ファイルを読んで講義ごとに確かめ、内容の確認の画面を出す（{@code POST /bulk/attendances/upload}。DB には書かない）。
     *
     * @param user  ログインしている人
     * @param file  アップロードされたファイル（なければ {@code null}）
     * @param model 画面の値を入れるモデル
     * @return 内容の確認の画面。始められない・ファイルにエラーがあるときは、ファイルの選択の画面
     * @throws IOException ファイルを読めなかったとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @PostMapping
    String check(CurrentUser user, @RequestParam(required = false) MultipartFile file, Model model) throws IOException {
        user.require(Permission.OWN_LECTURES_EDIT);
        return flow.check(user, file, null, model);
    }

    /**
     * 内容の確認の画面の「登録」（{@code POST /bulk/attendances/upload/register}）。講義ごとにもう一度確かめ、エラーのない講義だけを登録する。
     *
     * @param user  ログインしている人
     * @param text  ファイルの文字（内容の確認の画面の hidden の欄 {@code csv}）
     * @param model 画面の値を入れるモデル
     * @return 結果の画面。始められない・ファイルにエラーがあるときは、ファイルの選択の画面
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @PostMapping("/register")
    String register(CurrentUser user, @RequestParam(name = "csv", defaultValue = "") String text, Model model) {
        user.require(Permission.OWN_LECTURES_EDIT);
        return flow.register(user, text, null, model);
    }

    /**
     * 登録しなかった講義の行を CSV でダウンロードさせる（{@code POST /bulk/attendances/upload/errors}。結果の画面の hidden の欄を送り返す）。
     *
     * <p>中身はこの画面が作ったものを送り返すだけで、DB は読まない。大きすぎる・空の値は 400。
     *
     * @param user     ログインしている人
     * @param text     CSV の文字（結果の画面の hidden の欄 {@code errors}）
     * @param response 応答（UTF-8・BOM 付きの CSV）
     * @throws IOException 書き込めなかったとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @PostMapping("/errors")
    void errors(CurrentUser user, @RequestParam(name = "errors", defaultValue = "") String text,
            HttpServletResponse response) throws IOException {
        user.require(Permission.OWN_LECTURES_EDIT);
        flow.sendErrors(user, text, response, "attendances-errors_");
    }

    /**
     * テンプレートファイル（見出しと見本の 3 行）をダウンロードさせる（{@code GET /bulk/attendances/upload/template}、
     * {@code attendances-bulk-template.csv}）。
     *
     * <p>講義コード・学籍番号はテナントのルールに合う見本（登録されていないので、消さずにアップロードするとエラーになる）、実施日は今日（DB の日付）。
     *
     * @param user     ログインしている人
     * @param response 応答
     * @throws IOException 書き込めなかったとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @GetMapping("/template")
    void template(CurrentUser user, HttpServletResponse response) throws IOException {
        user.require(Permission.OWN_LECTURES_EDIT);
        TenantContext tenant = user.tenant();
        String today = calendar.today(tenant).toString();
        String lecture1 = codeRules.lectureCode(tenant).example(1);
        String lecture2 = codeRules.lectureCode(tenant).example(2);
        List<List<String>> samples = List.of(
                List.of(lecture1, today, "1", codeRules.studentCode(tenant).example(1), "001"),
                List.of(lecture1, today, "1", codeRules.studentCode(tenant).example(2), "002"),
                List.of(lecture2, today, "2", codeRules.studentCode(tenant).example(1), "001"));
        CsvUpload.writeTemplate(response, "attendances-bulk", AttendanceFileUploadFlow.columns(true), samples);
    }
}
