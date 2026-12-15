package net.mayuzumi.ams.attendance;

import java.io.IOException;
import java.util.List;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.util.UriComponentsBuilder;

import jakarta.servlet.http.HttpServletResponse;
import net.mayuzumi.ams.tenant.CodeRuleDirectory;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Permission;
import net.mayuzumi.ams.tenant.TenantCalendar;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.web.CsvUpload;

/**
 * 学生の詳細から使う出席の CSV ファイル（{@code /students/{学籍番号}/attendances/upload}・{@code …/csv}。2026-12-08。利用者の指示）。
 *
 * <p>講義の詳細の「CSV ファイルのアップロード」「出席データのダウンロード」「テンプレートファイルのダウンロード」の、学生の版。
 * 列は講義ごと・一括と同じ 5 列で、アップロードは出席の一括アップロードと同じ流れ・同じ決まり（{@link AttendanceFileUploadFlow}・{@link AttendanceFileUpload}）
 * （講義ごとにまとめ、エラーのある講義は 1 件も登録しない。同じ人は同時に 1 つ）で、次だけが違う：
 * <ul>
 *   <li>学籍番号は、この学生だけ（ほかの学籍番号の行がある講義はエラー）</li>
 *   <li>講義にない実施日・時限は追加しない（その行はエラー。追加すると、ほかの履修者全員の出席の行も作るため）</li>
 * </ul>
 * 出席データのダウンロードは、学生の出席の一覧と同じ範囲の講義の、入力してある出席の行（講義コード・実施日・時限の順。直してそのままアップロードできる）。
 *
 * <p>見られない学生は 404（学生の詳細と同じ範囲）。使えるのは、担当の講義の出席を変えられる立場（権限レベル 1〜5。ほかは 403）。
 * 出せる講義・変えられる講義の範囲は、講義ごと・一括と同じ（レベル 4 は、見るだけの講義もダウンロードできるが、アップロードはできない）。
 */
@Controller
@RequestMapping("/students/{studentCode}/attendances")
class StudentAttendanceCsvController {

    private final AttendanceFileUploadFlow flow;
    private final StudentAttendanceFiles students;
    private final CodeRuleDirectory codeRules;
    private final TenantCalendar calendar;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param flow      画面の流れ（ファイル操作の一括アップロードと共通。学籍番号をこの学生に限って使う）
     * @param students  学生と出席の読み出し（学生の出席の一覧と同じ範囲）
     * @param codeRules 講義コードのルール（テンプレートの見本）
     * @param calendar  今日の日付とダウンロードの日時（DB の時刻）
     */
    StudentAttendanceCsvController(AttendanceFileUploadFlow flow, StudentAttendanceFiles students,
            CodeRuleDirectory codeRules, TenantCalendar calendar) {
        this.flow = flow;
        this.students = students;
        this.codeRules = codeRules;
        this.calendar = calendar;
    }

    /**
     * ファイルの選択の画面を出す（{@code GET /students/{学籍番号}/attendances/upload}）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号
     * @param model       画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.NotFoundException 学生がいないとき、見られない学生のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @GetMapping("/upload")
    String form(CurrentUser user, @PathVariable String studentCode, Model model) {
        require(user, studentCode, model);
        return flow.showForm(model);
    }

    /**
     * ファイルを読んで講義ごとに確かめ、内容の確認の画面を出す（{@code POST …/upload}。DB には書かない）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号
     * @param file        アップロードされたファイル（なければ {@code null}）
     * @param model       画面の値を入れるモデル
     * @return 内容の確認の画面。始められない・ファイルにエラーがあるときは、ファイルの選択の画面
     * @throws IOException ファイルを読めなかったとき
     * @throws net.mayuzumi.ams.web.NotFoundException 学生がいないとき、見られない学生のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @PostMapping("/upload")
    String check(CurrentUser user, @PathVariable String studentCode,
            @RequestParam(required = false) MultipartFile file, Model model) throws IOException {
        StudentAttendanceFiles.StudentRef student = require(user, studentCode, model);
        return flow.check(user, file, student.studentCode(), model);
    }

    /**
     * 内容の確認の画面の「登録」（{@code POST …/upload/register}）。講義ごとにもう一度確かめ、エラーのない講義だけを登録する。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号
     * @param text        ファイルの文字（内容の確認の画面の hidden の欄 {@code csv}）
     * @param model       画面の値を入れるモデル
     * @return 結果の画面。始められない・ファイルにエラーがあるときは、ファイルの選択の画面
     * @throws net.mayuzumi.ams.web.NotFoundException 学生がいないとき、見られない学生のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @PostMapping("/upload/register")
    String register(CurrentUser user, @PathVariable String studentCode,
            @RequestParam(name = "csv", defaultValue = "") String text, Model model) {
        StudentAttendanceFiles.StudentRef student = require(user, studentCode, model);
        return flow.register(user, text, student.studentCode(), model);
    }

    /**
     * 登録しなかった講義の行を CSV でダウンロードさせる（{@code POST …/upload/errors}。決まりは一括アップロードと同じ）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号
     * @param text        CSV の文字（結果の画面の hidden の欄 {@code errors}）
     * @param response    応答（UTF-8・BOM 付きの CSV。中身の形が違えば 400）
     * @throws IOException 書き込めなかったとき
     * @throws net.mayuzumi.ams.web.NotFoundException 学生がいないとき、見られない学生のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @PostMapping("/upload/errors")
    void errors(CurrentUser user, @PathVariable String studentCode,
            @RequestParam(name = "errors", defaultValue = "") String text, HttpServletResponse response)
            throws IOException {
        StudentAttendanceFiles.StudentRef student = require(user, studentCode, null);
        flow.sendErrors(user, text, response, "attendances-" + student.studentCode() + "-errors_");
    }

    /**
     * テンプレートファイル（見出しと見本の 3 行）をダウンロードさせる（{@code GET …/upload/template}、{@code attendances-student-{学籍番号}-template.csv}）。
     *
     * <p>学籍番号はこの学生、講義コードはテナントのルールに合う見本（登録されていないので、消さずにアップロードするとエラーになる）、実施日は今日（DB の日付）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号
     * @param response    応答
     * @throws IOException 書き込めなかったとき
     * @throws net.mayuzumi.ams.web.NotFoundException 学生がいないとき、見られない学生のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @GetMapping("/upload/template")
    void template(CurrentUser user, @PathVariable String studentCode, HttpServletResponse response)
            throws IOException {
        StudentAttendanceFiles.StudentRef student = require(user, studentCode, null);
        TenantContext tenant = user.tenant();
        String today = calendar.today(tenant).toString();
        String lecture1 = codeRules.lectureCode(tenant).example(1);
        String lecture2 = codeRules.lectureCode(tenant).example(2);
        String code = student.studentCode();
        List<List<String>> samples = List.of(
                List.of(lecture1, today, "1", code, "001"),
                List.of(lecture1, today, "2", code, "002"),
                List.of(lecture2, today, "3", code, "001"));
        CsvUpload.writeTemplate(response, "attendances-student-" + code, AttendanceFileUploadFlow.columns(false), samples);
    }

    /**
     * 出席データをダウンロードさせる（{@code GET /students/{学籍番号}/attendances/csv}）。
     *
     * <p>学生の出席の一覧と同じ範囲の講義の、入力してある出席の行すべて（未入力の区分の行も。行のない時限は出さない）を、
     * テンプレートファイルと同じ形で、講義コード・実施日・時限の順に返す（直してそのままアップロードできる）。
     * ファイル名は {@code attendances-student-{学籍番号}_{yyyyMMdd-HHmmss}.csv}（日時は DB の {@code NOW()}）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号
     * @param response    応答
     * @throws IOException 書き込めなかったとき
     * @throws net.mayuzumi.ams.web.NotFoundException 学生がいないとき、見られない学生のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @GetMapping("/csv")
    void download(CurrentUser user, @PathVariable String studentCode, HttpServletResponse response)
            throws IOException {
        StudentAttendanceFiles.StudentRef student = require(user, studentCode, null);
        CsvUpload.writeCsv(response, "attendances-student-" + student.studentCode() + "_"
                + calendar.downloadTime(user.tenant()) + ".csv", AttendanceFileUploadFlow.columns(false),
                students.records(user, student));
    }

    // 見られる学生か（404）、担当の講義の出席を変えられる立場か（403）を確かめ、画面の見出しと行き先をモデルに入れる（model が null なら入れない）
    private StudentAttendanceFiles.StudentRef require(CurrentUser user, String studentCode, Model model) {
        StudentAttendanceFiles.StudentRef student = students.requireStudent(user, studentCode);
        user.require(Permission.OWN_LECTURES_EDIT);
        if (model != null) {
            String code = student.studentCode();
            // 出席区分のコードの一覧（ファイルの選択の画面の下。講義の詳細からのアップロードと同じ。2026-12-08。利用者の指示）
            model.addAttribute("choices", students.statusChoices(user));
            model.addAttribute("screen", new UploadScreen("出席の CSV ファイルのアップロード",
                    studentPath(code, "attendances", "upload"), studentPath(code), "← " + student.studentName(),
                    studentPath(code), "← " + student.studentName(),
                    "学生「" + student.studentName() + "」（" + code + "）の出席を保存します。学籍番号の欄には、どの行もこの学生の学籍番号を書いてください。"
                            + "講義にない実施日・時限は追加しません（講義の詳細で追加してください）。", false));
        }
        return student;
    }

    // 学生の詳細の下のパス（学籍番号は URL の 1 つの区切りとして符号化する。出席の一覧と同じ作り方。2026-12-09）
    private static String studentPath(String studentCode, String... segments) {
        return UriComponentsBuilder.fromPath("/students").pathSegment(studentCode).pathSegment(segments)
                .encode().build().toUriString();
    }
}
