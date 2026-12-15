package net.mayuzumi.ams.report;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import net.mayuzumi.ams.attribute.AttributeCatalog;
import net.mayuzumi.ams.attribute.AttributeDefinition;
import net.mayuzumi.ams.attribute.AttributeRepository;
import net.mayuzumi.ams.attribute.AttributeTarget;
import net.mayuzumi.ams.csvjob.CsvDownload;
import net.mayuzumi.ams.csvjob.CsvWatch;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Permission;
import net.mayuzumi.ams.tenant.TenantCalendar;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.web.Csv;
import net.mayuzumi.ams.web.CsvUpload;
import net.mayuzumi.ams.web.NotFoundException;
import net.mayuzumi.ams.web.Paging;
import net.mayuzumi.ams.web.PeriodInput;
import net.mayuzumi.ams.web.RememberedConditions;
import net.mayuzumi.ams.web.SearchKeyword;

/**
 * 上部メニュー「リスト」の画面（{@code /lists}）：出席率のリスト（①〜④、{@link RateList}）。全員が使える。
 *
 * <p>担当以外の講義を見られる立場（{@code Permission.ALL_LECTURES_VIEW}。権限レベル 1〜4）はすべての講義・学生を、
 * そうでない立場（レベル 5・6）は担当の講義とその履修者の分だけを数える。
 *
 * <p>条件を入れて「作成」を押すと（{@code run=1}）、同じ画面に結果を 1 ページ 50・100・300・1000 行（{@link Paging}。初期値は 50 行）で出す。CSV は同じ条件のすべての行。
 * 立場ごと・リストごとに必ず選ぶ属性（{@link RateList#requiredAttrLevel}）が選ばれていなければ、赤字を出して結果を出さない（CSV は 400）。
 *
 * <p>条件の属性と期間は、チェックボックスで cookie に覚えられる（{@link RememberedConditions}。{@link #show}）。CSV のダウンロードでは覚えない。
 */
@Controller
@RequestMapping("/lists")
class RateListController {

    private static final Logger log = LoggerFactory.getLogger(RateListController.class);

    private final RateRepository rates;
    private final AttributeRepository attributes;
    private final TenantCalendar calendar;
    private final CsvDownload download;
    private final RememberedConditions conditionMemory;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param rates      出席率のリストのリポジトリ
     * @param attributes 属性を読むリポジトリ（条件の欄を作る）
     * @param calendar   DB の日時（CSV のファイル名）
     * @param download   CSV を作って送る流れ（同じ人のロック・同時に作る数・進み具合のダイアログ。ファイル操作の一括ダウンロードと共通）
     * @param conditionMemory 条件の記憶（属性・期間の cookie）
     */
    RateListController(RateRepository rates, AttributeRepository attributes, TenantCalendar calendar,
            CsvDownload download, RememberedConditions conditionMemory) {
        this.rates = rates;
        this.attributes = attributes;
        this.calendar = calendar;
        this.download = download;
        this.conditionMemory = conditionMemory;
    }

    /**
     * リストのメニュー画面の 1 つのまとまり（「学生別リスト」「講義別リスト」）。
     *
     * @param heading 見出し（例：「学生別リスト」）
     * @param lists   このまとまりのリスト（{@link RateList} の順）
     */
    record MenuGroup(String heading, List<RateList> lists) {
    }

    /**
     * リストのメニュー画面を出す（{@code GET /lists}、①〜④ のリストへのリンク）。
     *
     * <p>リストは、絞り込みに使う属性の対象（{@link RateList#target()}）ごとに「学生別リスト」「講義別リスト」に分けて、
     * 学生別を先に出す（見出しの「学生」「講義」は {@link AttributeTarget#label()}）。
     *
     * <p>担当以外の講義を扱えない立場（一般教員など）には、どのリストにも担当していない講義の出席が入らないことを、
     * ここで強調して出す（4 つのリストに共通のため。各リストの画面には出さない）。
     *
     * @param user  ログインしている人
     * @param model 画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     */
    @GetMapping
    String index(CurrentUser user, Model model) {
        List<MenuGroup> groups = Stream.of(AttributeTarget.STUDENT, AttributeTarget.LECTURE)
                .map(target -> new MenuGroup(target.label() + "別リスト",
                        Arrays.stream(RateList.values()).filter(list -> list.target() == target).toList()))
                .toList();
        model.addAttribute("groups", groups);
        model.addAttribute("wholeTenant", user.can(Permission.ALL_LECTURES_VIEW));
        return "lists/index";
    }

    /**
     * リストの作成の画面を出す（{@code GET /lists/{種類}}）。
     *
     * <p>{@code run} があるときだけ結果を出す。必ず選ぶ属性は、「作成」を押したときだけ確かめる（はじめて開いたときに赤字を出さない）。
     *
     * <p>「属性を記憶する」「期間を記憶する」にチェックを入れて「作成」を押すと、属性・期間を cookie にも覚え、
     * メニューから開き直したときに欄に入れる（{@link RememberedConditions}。結果は「作成」を押すまで出さない）。
     * 4 つのリストで 1 つの cookie で、属性・期間・チェックの状態を、学生系（①②）と講義系（③④）で分けて覚える。
     *
     * @param user     ログインしている人
     * @param path     リストの種類（{@link RateList#path()}）
     * @param params   画面の入力（{@code q}・{@code attr_01} など・{@code from}・{@code to}・{@code run}・{@code page}・{@code size}・
     *                 {@code remember_attrs}・{@code remember_period}・{@code clear}）
     * @param request  今のリクエスト（ページ送りと CSV の URL を作る）
     * @param response 今のレスポンス（覚えた条件の cookie を付ける）
     * @param model    画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws NotFoundException リストの種類がないとき
     */
    @GetMapping("/{path}")
    String show(CurrentUser user, @PathVariable String path, @RequestParam Map<String, String> params,
            HttpServletRequest request, HttpServletResponse response, Model model) {
        RateList list = RateList.fromPath(path).orElseThrow(NotFoundException::new);
        TenantContext tenant = user.tenant();
        AttributeCatalog catalog = attributes.findCatalog(tenant, list.target());
        RememberedConditions.RateConditions remembered = conditionMemory.rateConditions(request, response, tenant,
                list.target() == AttributeTarget.STUDENT ? RememberedConditions.AttrGroup.STUDENT
                        : RememberedConditions.AttrGroup.LECTURE,
                params, catalog::knownColumnValues, PeriodInput::normalized);
        Map<String, String> shown = remembered.params();
        // 必須の属性は「作成」を押したときだけ確かめる（はじめて開いたときに赤字を出さない）
        Form form = form(user, list, catalog, shown, params.containsKey("run"));

        model.addAttribute("list", list);
        model.addAttribute("lists", RateList.values());
        model.addAttribute("catalog", catalog);
        model.addAttribute("selected", form.condition().attrValues());
        model.addAttribute("required", requiredColumns(user, list, catalog));
        model.addAttribute("q", form.condition().keyword());
        model.addAttribute("from", shown.getOrDefault("from", "").strip());
        model.addAttribute("to", shown.getOrDefault("to", "").strip());
        model.addAttribute("rememberAttrs", remembered.attrs());
        model.addAttribute("rememberPeriod", remembered.period());
        model.addAttribute("error", form.error().orElse(null));
        // 行数は結果がないときも、「作成」「条件をクリア」で出し直すときに残す
        model.addAttribute("sizeParam", Paging.sizeParam(request));
        boolean run = params.containsKey("run") && form.error().isEmpty();
        model.addAttribute("run", run);
        if (run) {
            List<RateStatus> statuses = rates.statuses(tenant);
            model.addAttribute("statuses", statuses);
            List<RateHeading> headings = headings(list, catalog, statuses);
            model.addAttribute("headings", headings);
            model.addAttribute("columns", headings.size());
            Paging paging = Paging.of(request, "/lists/" + list.path(), rates.count(tenant, list, form.condition()));
            paging.addTo(model);
            model.addAttribute("rows", rates.find(tenant, list, form.condition(), statuses,
                    paging.offset(), paging.size()));
            model.addAttribute("csvUrl", csvUrl(list, request));
        }
        return "lists/rate";
    }

    /**
     * 同じ条件のすべての行を、CSV ファイルでダウンロードさせる（{@code GET /lists/{種類}/csv}、UTF-8、Excel で開けるように BOM を付ける）。
     *
     * <p>ファイル名は {@code attendance-rate-{種類}_{日時}.csv}（日時は DB の日本時間。例：attendance-rate-students-summary_20261105-143012.csv）。
     * 並びは画面と同じ（①② は学籍番号・講義コード、③④ は講義コード・学籍番号の順）。{@code HEAD} では集計せず、ヘッダーだけを返す。
     *
     * <p>CSV は全件を集計するので重い。同じ人の CSV は、ほかの画面・ブラウザー・PC で作っているあいだは作らない（{@link RateRepository#forEachAlone}）。
     * そのときは、同じ条件のリストの画面に戻して理由を出す（{@code csvError}）。
     *
     * <p>このインスタンスで同時に作る CSV の数は、作っている CSV の進み具合から自動で決める（{@code CsvLimiter}。ファイル操作の一括の処理と共通の枠）。
     * 上限まで作っていれば、待たせずに「混み合っているため…」を出す。時間内（{@code ams.csv.job.time-limit}）に
     * 終わらないときは、途中でやめて「時間がかかりすぎるため…」を出す。
     *
     * <p>作って送る流れは、出席の一括ダウンロードと共通（{@link CsvDownload}）。
     * CSV は、いったん一時ファイルにすべて書き、最後まで書けてから送る（途中までのファイルは送らない）。
     * 作っている途中で失敗したとき（DB のエラーなど）は、ログに残し、リストの画面に戻して「CSV を作成できませんでした。…」を出す。
     * 一時ファイルは、送り終えたら（失敗したとき・ブラウザーとの接続が切れたときも）必ず消す。
     *
     * <p>URL に {@code dl}（英数字 8〜64 文字の印。{@code csv-download.js} が付ける）があれば、CSV を送り始めるときに
     * 同じ値の cookie（{@value CsvWatch#DOWNLOAD_COOKIE}）を付ける。画面はそれを見て、作っているあいだのダイアログを閉じる。
     *
     * <p>{@code dl} があれば、作っているあいだ、ダイアログと進み具合・キャンセル・画面が開いているかをやりとりする（{@link CsvWatch}）。
     * 「キャンセル」が押されたら、途中でやめて「CSV の作成をキャンセルしました。」を出す。
     * ダイアログからの問い合わせが {@link CsvWatch#POLL_TIMEOUT} のあいだ途切れたら（画面が閉じられた）、途中でやめる。
     *
     * @param user     ログインしている人
     * @param path     リストの種類
     * @param params   画面の入力（画面と同じ条件と {@code dl}）
     * @param request  今のリクエスト（{@code HEAD} か、https か、戻り先の URL）
     * @param response 応答（必ず選ぶ属性が選ばれていなければ 400）
     * @param redirect 作れないときに、リストの画面へ渡すメッセージ
     * @return CSV を返したとき・400 のときは {@code null}。作れないときは、リストの画面へのリダイレクト
     * @throws IOException       一時ファイルを作れなかったとき、送れなかったとき
     * @throws NotFoundException リストの種類がないとき
     */
    @GetMapping("/{path}/csv")
    String csv(CurrentUser user, @PathVariable String path, @RequestParam Map<String, String> params,
            HttpServletRequest request, HttpServletResponse response, RedirectAttributes redirect)
            throws IOException {
        RateList list = RateList.fromPath(path).orElseThrow(NotFoundException::new);
        TenantContext tenant = user.tenant();
        AttributeCatalog catalog = attributes.findCatalog(tenant, list.target());
        Form form = form(user, list, catalog, params, true);
        if (form.error().isPresent()) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST);
            return null;
        }
        String fileName = "attendance-rate-" + list.path() + "_" + calendar.downloadTime(tenant) + ".csv";
        if ("HEAD".equalsIgnoreCase(request.getMethod())) {
            CsvUpload.attachmentHeaders(response, fileName);
            return null;
        }
        List<RateStatus> statuses = rates.statuses(tenant);
        List<String> header = headings(list, catalog, statuses).stream().map(RateHeading::name).toList();
        Optional<CsvDownload.Refusal> refused = download.send(list, tenant, user.userId(), fileName, TEMP_PREFIX,
                params.get(CsvWatch.DOWNLOAD_PARAM), request, response,
                (out, permit, progress) -> rates.forEachAlone(tenant, user.userId(), list, form.condition(),
                        statuses, progress, () -> write(out, header, true),
                        row -> write(out, values(list, catalog, statuses, row), false)));
        if (refused.isEmpty()) {
            return null;
        }
        if (refused.get().userBusy()) {
            redirect.addFlashAttribute("csvUserBusy", true);
        }
        return backToList(list, request, redirect, refused.get().message());
    }

    /** CSV の一時ファイルの名前の先頭（{@code java.io.tmpdir} に作り、送り終えたら消す、テストからも使う）。 */
    static final String TEMP_PREFIX = "ams-rate-csv-";

    // 同じ条件のリストの画面（run=1。印の dl は外す）に戻し、理由を赤字で出す
    private static String backToList(RateList list, HttpServletRequest request, RedirectAttributes redirect,
            String message) {
        redirect.addFlashAttribute("csvError", message);
        return "redirect:" + UriComponentsBuilder.fromPath("/lists/" + list.path())
                .query(request.getQueryString())
                .replaceQueryParam(CsvWatch.DOWNLOAD_PARAM)
                .replaceQueryParam("run", "1")
                .build(true)
                .toUriString();
    }

    // 一時ファイルに 1 行書く（bom なら先頭に BOM も）。書けなければ UncheckedIOException
    private static void write(Writer out, List<String> values, boolean bom) {
        try {
            if (bom) {
                Csv.writeBom(out);
            }
            Csv.writeLine(out, values);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }


    private record Form(RateCondition condition, Optional<String> error) {
    }

    /**
     * 立場が指定しなければならない属性（t_user_roles の required_attr_level_*）。
     * attr_no が 1〜その値で、このテナントで定義されているもの（表示順。display_order は判定には使わない）
     */
    private static List<AttributeDefinition> requiredDefinitions(CurrentUser user, RateList list,
            AttributeCatalog catalog) {
        return catalog.definitionsUpTo(list.requiredAttrLevel(user.role()));
    }

    /** 画面で「（必須）」を付ける欄の列名 */
    private static List<String> requiredColumns(CurrentUser user, RateList list, AttributeCatalog catalog) {
        return requiredDefinitions(user, list, catalog).stream().map(AttributeDefinition::column).toList();
    }

    /**
     * 画面の入力から条件を作る。期間の日付が正しくなければ error。
     * 絞り込みに使う属性は、このテナントで定義されているものだけ。
     * checkRequired なら、立場が指定しなければならない属性が選ばれているかも確かめる
     */
    private static Form form(CurrentUser user, RateList list, AttributeCatalog catalog, Map<String, String> params,
            boolean checkRequired) {
        // 属性（登録されている形に直す）・必ず選ぶ属性・期間の決まりは、出席の一括ダウンロードと共通（AttributeCatalog・PeriodInput）
        Map<String, String> selected = catalog.columnValuesFrom(params);
        String keyword = SearchKeyword.of(params.get("q"));
        PeriodInput period = PeriodInput.of(params.get("from"), params.get("to"));
        Optional<String> required = checkRequired
                ? catalog.requiredError(list.requiredAttrLevel(user.role()), selected)
                : Optional.empty();
        String error = required.or(period::error).orElse(null);
        // 担当以外の講義も扱える立場はテナントのすべて（null）。一般教員は担当の講義の分だけ。
        // 学生別のリスト（①②）も、数えるのは見られる講義の出席なので、学生の範囲（studentViewerId）ではなく講義の範囲で決める
        String viewer = user.lectureViewerId();
        return new Form(new RateCondition(keyword, selected, period.from(), period.to(), viewer), Optional.ofNullable(error));
    }

    /**
     * 画面の表の列の見出し。集計の列は、授業時限数（出席すべき時限の数）、出席区分ごとの時限の数（表示順）、
     * 出席すべき時限に数える区分の % 、時限出席率の順。CSV の見出しと行の値（{@code values}）も、画面と同じこの並びにする
     */
    private static List<RateHeading> headings(RateList list, AttributeCatalog catalog, List<RateStatus> statuses) {
        List<RateHeading> headings = new ArrayList<>();
        List<RateHeading> student = List.of(new RateHeading("学籍番号", false), new RateHeading("氏名", false));
        List<RateHeading> lecture = List.of(new RateHeading("講義コード", false), new RateHeading("講義名", false));
        headings.addAll(list.studentFirst() ? student : lecture);
        catalog.definitions().forEach(d -> headings.add(new RateHeading(d.attrName(), false)));
        if (list.countsStudents()) {
            headings.add(new RateHeading("履修者数", true));
        }
        if (list.pairs()) {
            headings.addAll(list.studentFirst() ? lecture : student);
        }
        headings.add(new RateHeading("授業時限数", true));
        statuses.forEach(st -> headings.add(new RateHeading(st.statusName(), true)));
        statuses.stream().filter(RateStatus::countsAsRequired)
                .forEach(st -> headings.add(new RateHeading(st.statusName() + " (%)", true)));
        headings.add(new RateHeading("時限出席率 (%)", true));
        return headings;
    }

    private static List<String> values(RateList list, AttributeCatalog catalog, List<RateStatus> statuses,
            RateRow row) {
        List<String> values = new ArrayList<>();
        List<String> student = List.of(row.studentCode() == null ? "" : row.studentCode(),
                row.studentName() == null ? "" : row.studentName());
        List<String> lecture = List.of(row.lectureCode() == null ? "" : row.lectureCode(),
                row.lectureName() == null ? "" : row.lectureName());
        values.addAll(list.studentFirst() ? student : lecture);
        catalog.definitions().forEach(d -> values.add(catalog.valueName(row.attr(d.attrNo()))));
        if (list.countsStudents()) {
            values.add(String.valueOf(row.students()));
        }
        if (list.pairs()) {
            values.addAll(list.studentFirst() ? lecture : student);
        }
        values.add(String.valueOf(row.required()));
        row.counts().forEach(count -> values.add(String.valueOf(count)));
        // % は、出席すべき時限がなければ空にする
        for (int i = 0; i < statuses.size(); i++) {
            if (statuses.get(i).countsAsRequired()) {
                values.add(percent(row.statusRate(i)));
            }
        }
        values.add(percent(row.rate()));
        return values;
    }

    private static String percent(Integer percent) {
        return percent == null ? "" : String.valueOf(percent);
    }

    // 今の条件の CSV の URL（ページ・行数・run は外す）
    private static String csvUrl(RateList list, HttpServletRequest request) {
        return UriComponentsBuilder.fromPath("/lists/" + list.path() + "/csv")
                .query(request.getQueryString())
                .replaceQueryParam(Paging.PAGE_PARAM)
                .replaceQueryParam(Paging.SIZE_PARAM)
                .replaceQueryParam("run")
                .build(true)
                .toUriString();
    }
}
