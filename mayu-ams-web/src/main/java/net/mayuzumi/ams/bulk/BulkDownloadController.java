package net.mayuzumi.ams.bulk;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import net.mayuzumi.ams.attendance.AttendanceCsv;
import net.mayuzumi.ams.attribute.AttributeCatalog;
import net.mayuzumi.ams.attribute.AttributeDefinition;
import net.mayuzumi.ams.attribute.AttributeRepository;
import net.mayuzumi.ams.csvjob.CsvDownload;
import net.mayuzumi.ams.csvjob.CsvWatch;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Permission;
import net.mayuzumi.ams.tenant.TenantCalendar;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.web.Csv;
import net.mayuzumi.ams.web.PeriodInput;
import net.mayuzumi.ams.web.RememberedConditions;
import net.mayuzumi.ams.web.SearchKeyword;

/**
 * ファイル操作の出席の一括ダウンロード（【講義ごと】{@code /bulk/attendances/download}・【学生ごと】{@code /bulk/attendances/download/students}）。
 *
 * <p>2 つの違いは {@link BulkDownload} の値だけで、画面・流れ・決まりは同じ（2026-12-14 に 2 つのコントローラーをまとめた。時限出席リストと同じ形）。
 *
 * <p>条件（キーワード・属性・期間。【講義ごと】は出席率リストの講義別〈③④〉、【学生ごと】は学生別〈①②〉と同じ欄）に合う、入力してある出席の行を、
 * 1 つの CSV にする。列は一括アップロード・講義ごとの出席の CSV と同じ 5 列で、直してそのままアップロードできる。
 * 必ず選ぶ属性は、役割の「一括ダウンロード【講義ごと】／【学生ごと】の属性レベル」（{@code t_user_roles.required_attr_level_bulk_download}・
 * {@code required_attr_level_bulk_download_students}。2026-12-02・12-07 に利用者の指示で専用の設定にした）。
 *
 * <p>CSV の作り方は出席率リストの CSV と同じ（2026-12-02 に利用者が決めた）：同じ人は同時に 1 つ・同時にする数の枠（出席率リストと共通）、
 * 区切って読む、時間の上限、読み取りだけの 1 つのトランザクション、一時ファイルに最後まで書いてから送る、進み具合のダイアログ（{@link CsvWatch}）。
 *
 * <p>使えるのは、担当の講義の出席を変えられる人（権限レベル 1〜5）。ほかは 403。
 * 入るのは、その人が見られる講義：レベル 1〜4 はすべての講義（レベル 4 は担当以外の見るだけの講義も入る。2026-12-04。利用者の指示）、
 * レベル 5 は担当の講義だけ（【学生ごと】は担当の講義の履修者の、担当の講義の出席だけ）。
 * 一括アップロードで変えられるのは今までどおり出席を変えられる講義だけなので、レベル 4 がダウンロードしたファイルをそのままアップロードすると、
 * 担当以外の講義は講義ごとのエラーになる（利用者が今のままと決めた）。
 * 覚えた条件は、ファイル操作の cookie の、種類ごとの系統（{@link BulkDownload#attrGroup}）に入れる（講義ごとと学生ごとは別に覚える）。
 */
@Controller
class BulkDownloadController {

    /** 同じ人のほかの処理が動いていて、件数を数えなかったときの赤字。 */
    private static final String USER_BUSY_COUNT =
            "前の処理（CSV の作成・ダウンロード・アップロード、件数を数える）が終わるまで、件数は数えられません。終わってから、もう一度「件数を数える」を押してください。";

    /**
     * 一時ファイルの 1 行の見込みの大きさ（バイト）。メモリーの空きの確かめに使う。
     *
     * <p>講義コード・実施日・時限・学籍番号・出席区分と区切り・改行。本番の量で 541 万行・210 MB（1 行 約 39 バイト）だったので、少し大きめにする。
     */
    static final long ROW_BYTES = 40;

    private final BulkAttendanceRepository attendances;
    private final AttributeRepository attributes;
    private final TenantCalendar calendar;
    private final CsvDownload download;
    private final RememberedConditions conditionMemory;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param attendances 一括ダウンロードの行を読むリポジトリ
     * @param attributes  講義・学生の属性（条件の欄）
     * @param calendar    ダウンロードの日時（DB の時刻）
     * @param download    CSV を作って送る流れ（同じ人のロック・同時に作る数・進み具合のダイアログ。出席率リストの CSV と共通）
     * @param conditionMemory 条件の記憶（属性・期間の cookie）
     */
    BulkDownloadController(BulkAttendanceRepository attendances, AttributeRepository attributes,
            TenantCalendar calendar, CsvDownload download, RememberedConditions conditionMemory) {
        this.attendances = attendances;
        this.attributes = attributes;
        this.calendar = calendar;
        this.download = download;
        this.conditionMemory = conditionMemory;
    }

    private record Form(BulkDownloadCondition condition, Optional<String> error) {
    }

    /**
     * 【講義ごと】の条件の画面を出す（{@code GET /bulk/attendances/download}。決まりは {@link #show}）。
     *
     * @param user     ログインしている人
     * @param params   画面の入力（条件と {@code run}・{@code clear}・記憶のチェック）
     * @param request  今のリクエスト（覚えた条件の cookie）
     * @param response 今のレスポンス（覚える・消す cookie）
     * @param model    画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @GetMapping("/bulk/attendances/download")
    String lectures(CurrentUser user, @RequestParam Map<String, String> params, HttpServletRequest request,
            HttpServletResponse response, Model model) {
        return show(BulkDownload.LECTURES, user, params, request, response, model);
    }

    /**
     * 【学生ごと】の条件の画面を出す（{@code GET /bulk/attendances/download/students}。決まりは {@link #show}）。
     *
     * @param user     ログインしている人
     * @param params   画面の入力（条件と {@code run}・{@code clear}・記憶のチェック）
     * @param request  今のリクエスト（覚えた条件の cookie）
     * @param response 今のレスポンス（覚える・消す cookie）
     * @param model    画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @GetMapping("/bulk/attendances/download/students")
    String students(CurrentUser user, @RequestParam Map<String, String> params, HttpServletRequest request,
            HttpServletResponse response, Model model) {
        return show(BulkDownload.STUDENTS, user, params, request, response, model);
    }

    /**
     * 【講義ごと】の CSV を送る（{@code GET /bulk/attendances/download/csv}。決まりは {@link #csv}）。
     *
     * @param user     ログインしている人
     * @param params   画面の入力（条件と {@code dl}）
     * @param request  今のリクエスト（https か、戻り先の URL）
     * @param response 応答（必ず選ぶ属性が選ばれていなければ 400）
     * @param redirect 作れないときに、条件の画面へ渡すメッセージ
     * @return CSV を返したとき・400 のときは {@code null}。作れないときは、条件の画面へのリダイレクト
     * @throws IOException 一時ファイルを作れなかったとき、送れなかったとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @GetMapping("/bulk/attendances/download/csv")
    String lecturesCsv(CurrentUser user, @RequestParam Map<String, String> params, HttpServletRequest request,
            HttpServletResponse response, RedirectAttributes redirect) throws IOException {
        return csv(BulkDownload.LECTURES, user, params, request, response, redirect);
    }

    /**
     * 【学生ごと】の CSV を送る（{@code GET /bulk/attendances/download/students/csv}。決まりは {@link #csv}）。
     *
     * @param user     ログインしている人
     * @param params   画面の入力（条件と {@code dl}）
     * @param request  今のリクエスト（https か、戻り先の URL）
     * @param response 応答（必ず選ぶ属性が選ばれていなければ 400）
     * @param redirect 作れないときに、条件の画面へ渡すメッセージ
     * @return CSV を返したとき・400 のときは {@code null}。作れないときは、条件の画面へのリダイレクト
     * @throws IOException 一時ファイルを作れなかったとき、送れなかったとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 担当の講義の出席を変えられない立場のとき
     */
    @GetMapping("/bulk/attendances/download/students/csv")
    String studentsCsv(CurrentUser user, @RequestParam Map<String, String> params, HttpServletRequest request,
            HttpServletResponse response, RedirectAttributes redirect) throws IOException {
        return csv(BulkDownload.STUDENTS, user, params, request, response, redirect);
    }

    // 条件の画面。「件数を数える」（run=1）なら、条件に合う行とまとまり（講義・学生）の数と、CSV のリンクを出す。
    // 同じ人のほかの処理（CSV の作成・アップロード、件数）が動いていれば数えず、赤字を出す（前の処理が終わったら画面が赤字を消す。2026-12-04）。
    // 「属性を記憶する」「期間を記憶する」にチェックを入れて「件数を数える」を押すと、属性・期間を cookie に覚え、メニューから開き直したときに欄に入れる
    // （出席率リストと同じ決まり。RememberedConditions.conditions。2026-12-02。利用者の指示）。「条件をクリア」（clear=1）で、欄と覚えた条件・チェックを消す。
    // CSV のダウンロードでは覚えない
    private String show(BulkDownload kind, CurrentUser user, Map<String, String> params, HttpServletRequest request,
            HttpServletResponse response, Model model) {
        user.require(Permission.OWN_LECTURES_EDIT);
        TenantContext tenant = user.tenant();
        AttributeCatalog catalog = attributes.findCatalog(tenant, kind.target());
        RememberedConditions.RateConditions remembered = conditionMemory.conditions(request, response, tenant,
                RememberedConditions.Menu.BULK, kind.attrGroup(), params, catalog::knownColumnValues,
                PeriodInput::normalized);
        Map<String, String> shown = remembered.params();
        boolean run = params.containsKey("run");
        Form form = form(kind, user, catalog, shown, run);
        model.addAttribute("kind", kind);
        model.addAttribute("catalog", catalog);
        model.addAttribute("required", catalog.definitionsUpTo(kind.requiredAttrLevel(user.role())).stream()
                .map(AttributeDefinition::column).toList());
        model.addAttribute("selected", form.condition().attrValues());
        model.addAttribute("q", form.condition().keyword());
        model.addAttribute("from", shown.getOrDefault("from", "").strip());
        model.addAttribute("to", shown.getOrDefault("to", "").strip());
        model.addAttribute("rememberAttrs", remembered.attrs());
        model.addAttribute("rememberPeriod", remembered.period());
        model.addAttribute("error", form.error().orElse(null));
        model.addAttribute("ownOnly", form.condition().viewerUserId() != null);
        Optional<BulkAttendanceRepository.Count> counted = run && form.error().isEmpty()
                ? attendances.countAlone(tenant, user.userId(), kind, form.condition())
                : Optional.empty();
        if (run && form.error().isEmpty() && counted.isEmpty()) {
            model.addAttribute("csvError", USER_BUSY_COUNT);
            model.addAttribute("csvUserBusy", true);
        }
        model.addAttribute("run", counted.isPresent());
        if (counted.isPresent()) {
            BulkAttendanceRepository.Count count = counted.get();
            model.addAttribute("total", count.rows());
            model.addAttribute("groups", kind.groupCount(count.groups()));
            UriComponentsBuilder csvUrl = UriComponentsBuilder.fromPath(kind.path() + "/csv");
            conditionParams(params).forEach((name, value) -> csvUrl.queryParam(name, value));
            model.addAttribute("csvUrl", csvUrl.encode().build().toUriString());
        }
        return "bulk/download";
    }

    // 条件に合う出席を CSV にして送る。作り方は出席率リストの CSV と同じ（CsvDownload）。
    // 一時ファイルは Cloud Run ではメモリーの上にあるので、行を数えたあとに、見込みの大きさ（1 行 ROW_BYTES バイト）で
    // メモリーの空きを確かめる（CsvAdmission.Permit.reserve。2026-12-04）。ほかの処理のために足りなければ「混み合っている」、
    // ほかに何も動いていなくても足りなければ「大きすぎる」として、作らずに条件の画面に戻す
    private String csv(BulkDownload kind, CurrentUser user, Map<String, String> params, HttpServletRequest request,
            HttpServletResponse response, RedirectAttributes redirect) throws IOException {
        user.require(Permission.OWN_LECTURES_EDIT);
        TenantContext tenant = user.tenant();
        AttributeCatalog catalog = attributes.findCatalog(tenant, kind.target());
        Form form = form(kind, user, catalog, params, true);
        if (form.error().isPresent()) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST);
            return null;
        }
        Optional<CsvDownload.Refusal> refused = download.send(kind, tenant, user.userId(),
                kind.fileName(calendar.downloadTime(tenant)), kind.tempPrefix(), params.get(CsvWatch.DOWNLOAD_PARAM),
                request, response, (out, permit, progress) -> {
                    Csv.writeBom(out);
                    Csv.writeLine(out, AttendanceCsv.COLUMNS);
                    return attendances.forEachAlone(tenant, user.userId(), kind, form.condition(), progress,
                            rows -> permit.reserve(rows * ROW_BYTES),
                            row -> write(out, List.of(row.lectureCode(), row.lectureDate(), String.valueOf(row.periodNo()),
                                    row.studentCode(), row.statusCode())));
                });
        if (refused.isEmpty()) {
            return null;
        }
        if (refused.get().userBusy()) {
            redirect.addFlashAttribute("csvUserBusy", true);
        }
        return back(kind.path(), request, redirect, refused.get().message());
    }

    // 条件の欄を読む（属性はこのテナントの、その種類の属性の定義にあるものだけ。checkRequired なら必ず選ぶ属性も確かめる）
    private static Form form(BulkDownload kind, CurrentUser user, AttributeCatalog catalog, Map<String, String> params,
            boolean checkRequired) {
        // 属性（登録されている形に直す）・必ず選ぶ属性（役割の「一括ダウンロードの属性レベル」）・期間の決まりは、出席率リストと共通
        Map<String, String> selected = catalog.columnValuesFrom(params);
        PeriodInput period = PeriodInput.of(params.get("from"), params.get("to"));
        Optional<String> required = checkRequired
                ? catalog.requiredError(kind.requiredAttrLevel(user.role()), selected)
                : Optional.empty();
        String error = required.or(period::error).orElse(null);
        // すべての講義を見られる立場（レベル 1〜4。見るだけの講義も）は絞らない。ほかは担当の講義だけ（講義ごと・学生ごとで同じ。
        // 2026-12-04。前は ALL_LECTURES_EDIT で、レベル 4 も担当の講義だけだった）
        String viewer = user.can(Permission.ALL_LECTURES_VIEW) ? null : user.userId();
        return new Form(new BulkDownloadCondition(SearchKeyword.of(params.get("q")), selected, period.from(),
                period.to(), viewer),
                Optional.ofNullable(error));
    }

    /**
     * CSV のリンクに付ける条件を返す。
     *
     * @param params 画面の入力
     * @return {@code run}・{@code dl}・記憶のチェック・{@code clear} を除いたもの
     */
    private static Map<String, String> conditionParams(Map<String, String> params) {
        Map<String, String> result = new LinkedHashMap<>();
        params.forEach((name, value) -> {
            if (!"run".equals(name) && !CsvWatch.DOWNLOAD_PARAM.equals(name)
                    && !RememberedConditions.REMEMBER_ATTRS.equals(name)
                    && !RememberedConditions.REMEMBER_PERIOD.equals(name) && !RememberedConditions.CLEAR.equals(name)) {
                result.put(name, value);
            }
        });
        return result;
    }

    /**
     * 同じ条件の画面（{@code run=1}。印の {@code dl} は外す）に戻し、理由を赤字で出す。
     *
     * @param path     条件の画面の URL
     * @param request  今のリクエスト（条件）
     * @param redirect 画面へ渡すメッセージ
     * @param message  赤字の文
     * @return 条件の画面へのリダイレクト
     */
    private static String back(String path, HttpServletRequest request, RedirectAttributes redirect, String message) {
        redirect.addFlashAttribute("csvError", message);
        return "redirect:" + UriComponentsBuilder.fromPath(path)
                .query(request.getQueryString())
                .replaceQueryParam(CsvWatch.DOWNLOAD_PARAM)
                .replaceQueryParam("run", "1")
                .build(true)
                .toUriString();
    }

    /**
     * 一時ファイルに 1 行書く。
     *
     * @param out    一時ファイル
     * @param values 1 行の値
     * @throws UncheckedIOException 書けなかったとき
     */
    private static void write(Writer out, List<String> values) {
        try {
            Csv.writeLine(out, values);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
