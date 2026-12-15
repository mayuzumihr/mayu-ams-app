package net.mayuzumi.ams.attendance;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import jakarta.servlet.http.HttpServletResponse;
import net.mayuzumi.ams.lecture.LectureGuard;
import net.mayuzumi.ams.lecture.LectureRow;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.TenantCalendar;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.web.CsvUpload;
import net.mayuzumi.ams.web.CsvUploadLimits;

/**
 * 講義の出席の CSV ファイルのアップロードと、出席データのダウンロード
 * （{@code /lectures/{講義コード}/attendances/upload}・{@code …/csv}、流れは {@link CsvUpload}、列とチェックは {@link AttendanceCsv}）。
 *
 * <p>アップロードとテンプレートを使えるのは、その講義の出席を入力できる人（{@link LectureGuard#requireEdit}）。
 * 出席データのダウンロードは、見られる講義なら、担当の講義を変えられる立場（レベル 1〜5）が使える（レベル 4 は見るだけの講義も。{@link LectureGuard#requireDownload}。2026-12-04）。
 * 見られない講義は 404、見られるが使えなければ 403。
 * アップロードは 1. ファイルの選択 → 2. 内容の確認 →「登録」。DB に書き込むのは「登録」だけで、1 行でもエラーがあれば 1 件も保存しない。
 * ほかのアップロードと違い、すでにある出席は上書きし、講義にない実施日・時限は追加する。
 */
@Controller
@RequestMapping("/lectures/{lectureCode}/attendances")
class AttendanceCsvController {

    private final AttendanceRepository attendances;
    private final LectureGuard guard;
    private final AttendanceCsv csv;
    private final TenantCalendar calendar;
    private final CsvUploadLimits limits;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param attendances 出席のリポジトリ
     * @param guard       講義を扱えるかの判定
     * @param csv         出席の CSV ファイルの処理
     * @param calendar    ダウンロードのファイル名の日時を読む部品
     * @param limits      CSV ファイルのアップロードの上限
     */
    AttendanceCsvController(AttendanceRepository attendances, LectureGuard guard, AttendanceCsv csv,
            TenantCalendar calendar, CsvUploadLimits limits) {
        this.attendances = attendances;
        this.guard = guard;
        this.csv = csv;
        this.calendar = calendar;
        this.limits = limits;
    }

    /**
     * 出席の CSV ファイルのアップロードの画面を出す（{@code GET /lectures/{講義コード}/attendances/upload}）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード
     * @param model       画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.NotFoundException 講義がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、変えられない講義のとき
     */
    @GetMapping("/upload")
    String uploadForm(CurrentUser user, @PathVariable String lectureCode, Model model) {
        LectureRow lecture = guard.requireEdit(user, lectureCode);
        return csv.showForm(user.tenant(), lecture, List.of(), model);
    }

    /**
     * ファイルを読んでチェックし、エラーがなければ内容の確認の画面を出す（{@code POST …/upload}）。DB には書き込まない。
     *
     * <p>講義にない実施日・時限は、確認の画面に一覧を出す（「登録」で追加する）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード
     * @param file        アップロードされたファイル（なければ {@code null}）
     * @param model       画面の値を入れるモデル
     * @return 内容の確認の画面のテンプレートの名前。エラーがあれば、エラーを出したファイルの選択の画面
     * @throws IOException ファイルを読めなかったとき
     * @throws net.mayuzumi.ams.web.NotFoundException 講義がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、変えられない講義のとき
     */
    @PostMapping("/upload")
    String upload(CurrentUser user, @PathVariable String lectureCode,
            @RequestParam(required = false) MultipartFile file, Model model) throws IOException {
        LectureRow lecture = guard.requireEdit(user, lectureCode);
        TenantContext tenant = user.tenant();
        Optional<String> text = limits.attendances().lecture().text(file);
        if (text.isEmpty()) {
            return csv.showForm(tenant, lecture, List.of(limits.attendances().lecture().fileError(file)), model);
        }
        AttendanceCsv.Result result = csv.check(tenant, lecture, text.get());
        if (!result.checked().errors().isEmpty()) {
            return csv.showForm(tenant, lecture, result.checked().errors(), model);
        }
        return csv.showConfirm(lecture, result, text.get(), model);
    }

    /**
     * 内容の確認の画面の「登録」（{@code POST …/upload/register}）。
     *
     * <p>ファイルの文字をもう一度チェックして、講義にない実施日・時限の追加と、すべての出席の保存を 1 つのトランザクションで行う
     * （{@link AttendanceRepository#saveWithPeriods}。同時に書き込まれて DB が「やり直して」と返したら、やり直す）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード
     * @param text        ファイルの文字（確認の画面の hidden の欄 {@code csv}）
     * @param model       画面の値を入れるモデル（エラーのとき）
     * @param redirect    保存したときのメッセージを渡す
     * @return 保存したら出席の一覧（{@code /lectures/{講義コード}/attendances}）へのリダイレクト、
     *         エラーがあればファイルの選択の画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.NotFoundException 講義がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、変えられない講義のとき
     */
    @PostMapping("/upload/register")
    String register(CurrentUser user, @PathVariable String lectureCode,
            @RequestParam(name = "csv", defaultValue = "") String text, Model model, RedirectAttributes redirect) {
        LectureRow lecture = guard.requireEdit(user, lectureCode);
        TenantContext tenant = user.tenant();
        if (limits.attendances().lecture().text(text).isEmpty()) {
            return csv.showForm(tenant, lecture, List.of(limits.attendances().lecture().tooLargeError()), model);
        }
        AttendanceCsv.Result result = csv.check(tenant, lecture, text);
        CsvUpload.Checked<AttendanceCsv.Entry> checked = result.checked();
        if (!checked.errors().isEmpty()) {
            return csv.showForm(tenant, lecture, checked.errors(), model);
        }
        AttendanceRepository.UploadResult saved;
        try {
            saved = attendances.saveWithPeriods(tenant, lecture.lectureCode(), result.newPeriods(),
                    checked.rows().stream().map(AttendanceCsv.Entry::cell).toList());
        } catch (DataIntegrityViolationException | ConcurrencyFailureException e) {
            return csv.showForm(tenant, lecture, List.of(CsvUpload.changedError()), model);
        }
        String added = saved.addedPeriods() == 0 ? "" : "。実施日・時限を " + saved.addedPeriods() + " 件追加";
        redirect.addFlashAttribute("message", "CSV ファイルから " + checked.rows().size() + " 件の出席を保存しました（"
                + saved.changed() + " 件を変更" + added + "）。");
        return "redirect:" + AttendanceCsv.basePath(lecture);
    }

    /**
     * テンプレートファイル（見出しと見本の行）をダウンロードさせる（{@code GET …/upload/template}）。
     *
     * <p>ファイル名は {@code attendances-{講義コード}-template.csv}。見本の行の学籍番号は {@code CodeRule.example}
     * （履修者ではないので、消さずにアップロードするとエラー）、実施日・時限は講義の最初の時限（なければ今日の 1 限）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード
     * @param response    応答
     * @throws IOException 書き込めなかったとき
     * @throws net.mayuzumi.ams.web.NotFoundException 講義がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、変えられない講義のとき
     */
    @GetMapping("/upload/template")
    void template(CurrentUser user, @PathVariable String lectureCode, HttpServletResponse response)
            throws IOException {
        LectureRow lecture = guard.requireEdit(user, lectureCode);
        CsvUpload.writeTemplate(response, "attendances-" + lecture.lectureCode(), csv.columns(user.tenant(), lecture),
                csv.samples(user.tenant(), lecture));
    }

    /**
     * 出席データをダウンロードさせる（{@code GET /lectures/{講義コード}/attendances/csv}）。
     *
     * <p>講義に登録されている出席の行すべて（未入力の区分の行も。行のない学生は出さない）を、テンプレートファイルと同じ形で、
     * 実施日・時限・学籍番号の順に返す（直してそのままアップロードできる）。
     * ファイル名は {@code attendances-{講義コード}_{yyyyMMdd-HHmmss}.csv}（日時は DB の {@code NOW()}）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード
     * @param response    応答
     * @throws IOException 書き込めなかったとき
     * @throws net.mayuzumi.ams.web.NotFoundException 講義がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、ダウンロードできない立場（レベル 6）のとき
     */
    @GetMapping("/csv")
    void download(CurrentUser user, @PathVariable String lectureCode, HttpServletResponse response)
            throws IOException {
        // 見るだけの講義（レベル 4 の担当以外の講義）でもダウンロードできる（2026-12-04。出席の一括ダウンロードと同じ範囲）
        LectureRow lecture = guard.requireDownload(user, lectureCode);
        TenantContext tenant = user.tenant();
        CsvUpload.writeCsv(response, "attendances-" + lecture.lectureCode() + "_" + calendar.downloadTime(tenant) + ".csv",
                csv.columns(tenant, lecture), csv.records(tenant, lecture));
    }
}
