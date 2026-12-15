package net.mayuzumi.ams.attendance;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import org.springframework.stereotype.Component;
import org.springframework.ui.Model;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletResponse;
import net.mayuzumi.ams.csvjob.CsvMessages;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.TenantCalendar;
import net.mayuzumi.ams.web.Csv;
import net.mayuzumi.ams.web.CsvUpload;
import net.mayuzumi.ams.web.CsvUploadLimits;

/**
 * 出席の CSV ファイルを講義ごとにまとめてアップロードする画面の流れ（ファイルの選択 → 内容の確認 → 登録 → 結果 → エラーの行の CSV）。
 *
 * <p>ファイル操作の一括アップロード（{@code bulk.BulkAttendanceController}、{@code /bulk/attendances/upload}）と、
 * 学生の詳細からのアップロード（{@link StudentAttendanceCsvController}）の 2 つの入口が使う。2026-12-14 に、前は一括のコントローラーの
 * static のメソッドを学生の詳細のコントローラーから呼んでいた形を、この部品にまとめた。
 * 入口ごとの違いは、モデルの {@code screen}（{@link UploadScreen}。見出し・行き先・説明）と、学籍番号を 1 人の学生に限るか（{@code onlyStudent}）だけ。
 * 決まり（講義ごとに止める・同じ人は同時に 1 つ・時間の上限）は {@link AttendanceFileUpload}。
 *
 * <p>講義の詳細からのアップロード（{@link AttendanceCsvController}）は、1 つの講義で完結する別の機能で、この流れは使わない（2026-12-14 に利用者と整理した）。
 * 学生の詳細からは、いくつもの講義にまたがるので、講義ごとに止める一括の流れを、1 人の学生に限って使う。
 *
 * <p>入口のコントローラーは、権限（と見られる学生か）を確かめ、モデルに {@code screen} を入れてから呼ぶ。
 */
@Component
public class AttendanceFileUploadFlow {

    private final AttendanceFileUpload upload;
    private final CsvUploadLimits limits;
    private final TenantCalendar calendar;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param upload   講義ごとにまとめて確かめ・登録する処理
     * @param limits   アップロードの上限（{@code ams.csv.upload.attendances.bulk}）
     * @param calendar エラーの行の CSV のファイル名の日時（DB の時刻）
     */
    AttendanceFileUploadFlow(AttendanceFileUpload upload, CsvUploadLimits limits, TenantCalendar calendar) {
        this.upload = upload;
        this.limits = limits;
        this.calendar = calendar;
    }

    /**
     * ファイルの選択の画面を出す（見出しと行き先はモデルの {@code screen}）。
     *
     * @param model 画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     */
    public String showForm(Model model) {
        return showForm(List.of(), null, false, model);
    }

    /**
     * ファイルを読んで講義ごとに確かめ、内容の確認の画面を出す（DB には書かない）。
     *
     * @param user        ログインしている人
     * @param file        アップロードされたファイル（なければ {@code null}）
     * @param onlyStudent 学籍番号をこの学生（登録されている形）に限る。限らないなら {@code null}
     * @param model       画面の値を入れるモデル
     * @return 内容の確認の画面。始められない・ファイルにエラーがあるときは、ファイルの選択の画面
     * @throws IOException ファイルを読めなかったとき
     */
    public String check(CurrentUser user, MultipartFile file, String onlyStudent, Model model) throws IOException {
        Optional<String> text = limits.attendances().bulk().text(file);
        if (text.isEmpty()) {
            return showForm(List.of(limits.attendances().bulk().fileError(file)), null, false, model);
        }
        AttendanceFileUpload.Outcome outcome = upload.check(user, text.get(), onlyStudent);
        Optional<String> stop = stopped(outcome, model, "確かめ");
        if (stop.isPresent()) {
            return stop.get();
        }
        model.addAttribute("outcome", outcome);
        model.addAttribute("ready", outcome.count(AttendanceFileUpload.Status.READY));
        model.addAttribute("notReady", outcome.lectures().size() - outcome.count(AttendanceFileUpload.Status.READY));
        model.addAttribute("csv", text.get());
        return "bulk/upload-confirm";
    }

    /**
     * 内容の確認の画面の「登録」。講義ごとにもう一度確かめ、エラーのない講義だけを登録して、結果の画面を出す。
     *
     * @param user        ログインしている人
     * @param text        ファイルの文字（内容の確認の画面の hidden の欄 {@code csv}）
     * @param onlyStudent 学籍番号をこの学生（登録されている形）に限る。限らないなら {@code null}
     * @param model       画面の値を入れるモデル
     * @return 結果の画面。始められない・ファイルにエラーがあるときは、ファイルの選択の画面
     */
    public String register(CurrentUser user, String text, String onlyStudent, Model model) {
        if (limits.attendances().bulk().text(text).isEmpty()) {
            return showForm(List.of(limits.attendances().bulk().tooLargeError()), null, false, model);
        }
        AttendanceFileUpload.Outcome outcome = upload.register(user, text, onlyStudent);
        // 登録の途中で時間切れになったときは、登録し終えた講義があるので、結果の画面を出す
        Optional<String> stop = outcome.stopped() ? Optional.empty() : stopped(outcome, model, "登録");
        if (stop.isPresent()) {
            return stop.get();
        }
        model.addAttribute("outcome", outcome);
        model.addAttribute("saved", outcome.count(AttendanceFileUpload.Status.SAVED));
        model.addAttribute("notSaved", outcome.lectures().size() - outcome.count(AttendanceFileUpload.Status.SAVED));
        model.addAttribute("errorCsv", AttendanceFileUpload.errorCsv(outcome));
        return "bulk/upload-result";
    }

    /**
     * 結果の画面から送り返されたエラーの行の CSV を、そのまま CSV として送る。形が違う・大きすぎる・空なら 400。
     *
     * <p>中身は結果の画面が作ったものを送り返すだけで、DB は読まない。
     *
     * @param user       ログインしている人
     * @param text       CSV の文字（結果の画面の hidden の欄 {@code errors}）
     * @param response   応答（UTF-8・BOM 付きの CSV）
     * @param namePrefix ファイル名の前の部分（後ろに日時と {@code .csv} を付ける）
     * @throws IOException 書き込めなかったとき
     */
    public void sendErrors(CurrentUser user, String text, HttpServletResponse response, String namePrefix)
            throws IOException {
        // 送り返された文字は、5 列と理由の CSV として読めるものだけ（ほかの中身を、このアプリの CSV として返さない）
        if (text.isEmpty() || text.length() > limits.attendances().bulk().maxBytes().toBytes() * 2
                || !looksLikeErrorCsv(text)) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        CsvUpload.attachmentHeaders(response, namePrefix + calendar.downloadTime(user.tenant()) + ".csv");
        Writer out = response.getWriter();
        Csv.writeBom(out);
        out.write(text);
        out.flush();
    }

    /**
     * CSV の列（講義ごとの出席の CSV と同じ 5 列）。テンプレートファイルの見出しと、ファイルの選択の画面の説明に使う。
     *
     * @param addsPeriods 講義にない実施日・時限を追加するか（実施日の列の説明を変える。学生の詳細からは {@code false}）
     * @return 列
     */
    public static List<CsvUpload.Column> columns(boolean addsPeriods) {
        // 説明は列の並び（AttendanceCsv.COLUMNS）と同じ順。名前は COLUMNS から取る
        List<String> notes = List.of(
                "出席を変更できる講義の講義コード。1 つのファイルに、いくつの講義の行を書いてもよい（並び順は問わない）",
                "yyyy-MM-dd か yyyy/MM/dd の形（月・日は 1 桁でもよい）。" + (addsPeriods
                        ? "講義にない実施日・時限は、登録のときに追加する"
                        : "講義にある実施日・時限だけ（講義にない実施日・時限は、エラーになる）"),
                "時限の番号（数字）",
                "その講義の履修者の学籍番号",
                "出席区分コード（例：001）。前の 0 は省いてもよい（1 は 001 として読む）");
        List<String> names = AttendanceCsv.COLUMNS;
        return IntStream.range(0, names.size())
                .mapToObj(i -> new CsvUpload.Column(names.get(i), true, notes.get(i)))
                .toList();
    }

    // エラーの行の CSV の形か（見出しが 5 列＋「エラーの理由」で、どの行も 6 列以下）
    private static boolean looksLikeErrorCsv(String text) {
        Csv.Parsed parsed = Csv.parse(text);
        if (parsed.error().isPresent() || parsed.records().isEmpty()) {
            return false;
        }
        List<String> header = new ArrayList<>(AttendanceCsv.COLUMNS);
        header.add(AttendanceFileUpload.REASON);
        return parsed.records().getFirst().equals(header)
                && parsed.records().stream().allMatch(r -> r.size() <= header.size());
    }

    // 始められなかった・ファイルのエラー・時間がかかりすぎたときは、ファイルの選択の画面に戻す。戻さなくてよければ空
    private Optional<String> stopped(AttendanceFileUpload.Outcome outcome, Model model, String step) {
        if (outcome.refusal() == AttendanceFileUpload.Refusal.USER_BUSY) {
            return Optional.of(showForm(List.of(), CsvMessages.USER_BUSY_UPLOAD, true, model));
        }
        if (outcome.refusal() == AttendanceFileUpload.Refusal.BUSY) {
            return Optional.of(showForm(List.of(), CsvMessages.BUSY_UPLOAD, false, model));
        }
        if (!outcome.fileErrors().isEmpty()) {
            return Optional.of(showForm(outcome.fileErrors(), null, false, model));
        }
        if (outcome.stopped()) {
            return Optional.of(showForm(List.of(), "時間がかかりすぎるため、" + step
                    + "を途中でやめました。何も登録していません。ファイルを分けてから、もう一度アップロードしてください。", false, model));
        }
        return Optional.empty();
    }

    // ファイルの選択の画面（errors はファイルのエラー、message は赤字、userBusy は同じ人のほかの処理が動いているか〈終わったら赤字を消す〉）
    private String showForm(List<String> errors, String message, boolean userBusy, Model model) {
        limits.addErrorsTo(model, errors);
        model.addAttribute("message", message);
        model.addAttribute("userBusy", userBusy);
        // 見出しと行き先（screen）は、入口のコントローラーがモデルに入れてある
        UploadScreen screen = (UploadScreen) model.getAttribute("screen");
        model.addAttribute("columns", columns(screen == null || screen.addsPeriods()));
        CsvUploadLimits.addTo(model, limits.attendances().bulk());
        return "bulk/upload";
    }
}
