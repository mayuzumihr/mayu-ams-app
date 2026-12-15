package net.mayuzumi.ams.lecture;

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import net.mayuzumi.ams.attribute.AttributeCatalog;
import net.mayuzumi.ams.attribute.AttributeRepository;
import net.mayuzumi.ams.attribute.AttributeTarget;
import net.mayuzumi.ams.lecture.LectureStudentRepository.AddResult;
import net.mayuzumi.ams.lecture.LectureStudentRepository.StudentAddResult;
import net.mayuzumi.ams.tenant.CodeRule;
import net.mayuzumi.ams.tenant.CodeRuleDirectory;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Permission;
import net.mayuzumi.ams.tenant.LecturePeriodRuleDirectory;
import net.mayuzumi.ams.tenant.TenantCalendar;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.UnrecordedStatusDirectory;
import net.mayuzumi.ams.web.BulkDelete;
import net.mayuzumi.ams.web.CodeStart;
import net.mayuzumi.ams.web.CsvUpload;
import net.mayuzumi.ams.web.FormText;
import net.mayuzumi.ams.web.ListReturn;
import net.mayuzumi.ams.web.NotFoundException;
import net.mayuzumi.ams.web.Paging;
import net.mayuzumi.ams.web.RememberedConditions;
import net.mayuzumi.ams.web.ReservedCodes;
import net.mayuzumi.ams.web.SearchKeyword;

/**
 * 講義の画面（{@code /lectures}）。講義の一覧・詳細・登録・変更・削除、CSV ファイルのアップロード、講義担当と履修者の追加・削除。
 *
 * <p>一覧・詳細は全員が見られる。担当以外の講義を見られる立場（{@link Permission#ALL_LECTURES_VIEW}。権限レベル 1〜4）は
 * すべての講義を、そうでない立場（レベル 5・6）は担当の講義だけを見られる（ほかの講義の詳細は 404。{@link LectureGuard}）。
 * 講義の登録・変更・削除と CSV は、講義を編集できる立場（{@link Permission#LECTURES_EDIT}。管理者・事務職員）だけ。
 * 講義担当の追加・削除は、役割に「講義担当者を操作できる」がある人（{@link Permission#INSTRUCTORS_ASSIGN}）が、見られる講義でできる
 * （{@link LectureGuard#requireInstructorManage}）。
 * 履修者の追加・削除は、その講義を変えられる人（{@link LectureGuard#requireEdit}）ができる。
 *
 * <p>登録は 2 ページ（1. 基本情報 → 2. 属性情報）。属性の欄は、このテナントの講義の属性の定義から作り、属性の数や意味をコードに書かない。
 */
@Controller
@RequestMapping("/lectures")
class LectureController {

    private static final String LIST_PATH = "/lectures";
    /** 講義名の最大の文字数（{@code t_lectures.lecture_name}）。 */
    static final int NAME_MAX = 100;
    /** 講義の年度の最小（年度を管理しないテナントの 0 を入れる画面は、まだ作っていない）。 */
    static final int YEAR_MIN = 2000;
    /** 講義の年度の最大。 */
    static final int YEAR_MAX = 2100;

    private final LectureRepository lectures;
    private final LectureInstructorRepository instructors;
    private final LectureStudentRepository students;
    private final LecturePeriodRepository periods;
    private final TenantCalendar calendar;
    private final LectureLimits lectureLimits;
    private final RememberedConditions conditionMemory;
    private final AttributeRepository attributes;
    private final LectureGuard guard;
    private final CodeRuleDirectory codeRules;
    private final LecturePeriodRuleDirectory periodRules;
    private final LectureCsv csv;
    private final UnrecordedStatusDirectory unrecorded;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param lectures    講義のリポジトリ
     * @param instructors 講義担当のリポジトリ
     * @param students    履修者のリポジトリ
     * @param periods     実施日・時限のリポジトリ
     * @param attributes  属性を読むリポジトリ
     * @param guard       講義を扱えるかの判定
     * @param codeRules   講義コードのルールを読む部品
     * @param periodRules 時限の最大番号を読む部品
     * @param csv         講義の CSV ファイルの処理
     * @param calendar    今日の日付を読む部品
     * @param lectureLimits 一度に扱える数の上限（{@code ams.lectures}。履修者・講義担当の追加、講義担当の検索）
     * @param conditionMemory 条件の記憶（一覧の属性の cookie）
     * @param unrecorded  未入力の出席区分（時限のある講義に履修者を足すときに、登録されているかを確かめる）
     */
    LectureController(LectureRepository lectures, LectureInstructorRepository instructors,
            LectureStudentRepository students, LecturePeriodRepository periods, AttributeRepository attributes,
            LectureGuard guard, CodeRuleDirectory codeRules, LecturePeriodRuleDirectory periodRules, LectureCsv csv,
            TenantCalendar calendar, LectureLimits lectureLimits, RememberedConditions conditionMemory,
            UnrecordedStatusDirectory unrecorded) {
        this.lectures = lectures;
        this.instructors = instructors;
        this.students = students;
        this.periods = periods;
        this.attributes = attributes;
        this.guard = guard;
        this.codeRules = codeRules;
        this.periodRules = periodRules;
        this.csv = csv;
        this.calendar = calendar;
        this.lectureLimits = lectureLimits;
        this.conditionMemory = conditionMemory;
        this.unrecorded = unrecorded;
    }

    /**
     * 詳細・登録の画面の「← 講義一覧」の戻り先を、すべての画面のモデルに入れる。
     *
     * @param request 今のリクエスト
     * @return 最後に表示した一覧と同じ条件の一覧の URL（{@link ListReturn}）
     */
    @ModelAttribute("listUrl")
    String listUrl(HttpServletRequest request) {
        return ListReturn.url(request, LIST_PATH);
    }

    /**
     * 講義の一覧を出す（{@code GET /lectures}、1 ページ 50・100・300・1000 行、{@link Paging}）。条件は {@link ListReturn} で覚える。
     *
     * <p>「属性を記憶する」にチェックを入れて絞り込むと、属性を cookie にも覚え、メニューから開き直したときに欄に入れる
     * （{@link RememberedConditions}。一覧は「絞り込む」を押すまで絞り込まない）。
     * @param user    ログインしている人（一般教員は担当の講義だけ）
     * @param params  画面の入力（{@code q}、講義の属性の欄 {@code attr_01} など、{@code page}、{@code size}、{@code remember_attrs}、{@code clear}）
     * @param request  今のリクエスト（条件を覚え、ページ送りの URL を作る）
     * @param response 今のレスポンス（覚えた属性の cookie を付ける）
     * @param model    画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     */
    @GetMapping
    String list(CurrentUser user, @RequestParam Map<String, String> params, HttpServletRequest request,
            HttpServletResponse response, Model model) {
        ListReturn.remember(request, LIST_PATH);
        TenantContext tenant = user.tenant();
        AttributeCatalog catalog = attributes.findCatalog(tenant, AttributeTarget.LECTURE);
        Map<String, String> selected = catalog.columnValuesFrom(params);
        // 覚えた属性（cookie）は、メニューから開いたときに欄に入れるだけで、一覧は絞り込まない。
        // 条件の欄から送ったリクエストには、いつも q（キーワード）がある
        RememberedConditions.ListAttributes remembered = conditionMemory.listAttributes(request, response,
                tenant, RememberedConditions.Menu.LECTURES, params, params.containsKey("q"), selected,
                catalog::knownColumnValues);
        String keyword = SearchKeyword.of(params.get("q"));
        LectureFilter filter = new LectureFilter(keyword, user.lectureViewerId(), remembered.filter());

        Paging paging = Paging.of(request, LIST_PATH, lectures.count(tenant, filter));

        model.addAttribute("catalog", catalog);
        model.addAttribute("selected", remembered.form());
        model.addAttribute("rememberAttrs", remembered.remember());
        model.addAttribute("q", keyword);
        model.addAttribute("wholeTenant", user.can(Permission.ALL_LECTURES_VIEW));
        model.addAttribute("canEditLecture", user.can(Permission.LECTURES_EDIT));
        paging.addTo(model);
        model.addAttribute("sizeParam", Paging.sizeParam(request));
        model.addAttribute("lectures", lectures.find(tenant, filter, paging.offset(), paging.size()));
        model.addAttribute("dataUrl", csv.dataUrl(request));
        return "lectures/list";
    }

    /**
     * 講義データ（一覧と同じ条件のすべての講義）をダウンロードさせる（{@code GET /lectures/upload/data}）。管理者・事務職員だけ。
     *
     * <p>列はテンプレートファイルと同じ（{@link LectureCsv#records}）。条件は一覧の URL と同じ（{@code q}、講義の属性の欄）で、
     * 覚えた属性（cookie）は使わない（一覧も、メニューから開いたときは絞り込まないため）。ページには分けない。
     * ファイル名は {@code lectures_{yyyyMMdd-HHmmss}.csv}（日時は DB の {@code NOW()}）。
     * URL を {@code /lectures/upload/…} にしているのは、講義の詳細の URL（{@code /lectures/{講義コード}}）とぶつけないため。
     *
     * @param user     ログインしている人
     * @param params   一覧の条件（{@code q}、講義の属性の欄 {@code attr_01} など）
     * @param response 応答
     * @throws IOException 書き込めなかったとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @GetMapping("/upload/data")
    void download(CurrentUser user, @RequestParam Map<String, String> params, HttpServletResponse response)
            throws IOException {
        user.require(Permission.LECTURES_EDIT);
        TenantContext tenant = user.tenant();
        AttributeCatalog catalog = attributes.findCatalog(tenant, AttributeTarget.LECTURE);
        LectureFilter filter = new LectureFilter(SearchKeyword.of(params.get("q")), user.lectureViewerId(),
                catalog.columnValuesFrom(params));
        csv.writeData(tenant, calendar.downloadTime(tenant),
                csv.records(tenant, lectures.find(tenant, filter, 0, Integer.MAX_VALUE)), response);
    }

    /**
     * 講義の登録の 1 ページ目を出す（{@code GET /lectures/new}）。管理者・事務職員だけ（管理職教員・一般教員は 403）。
     *
     * <p>1 ページ目で講義コード・講義名（{@code t_lectures}）を、2 ページ目で講義の年度と属性（{@code t_lecture_attributes}）を入力する
     * （学生の登録と同じ形）。年度（{@code fiscal_year}、数字）と属性はどちらも入力し、片方からもう片方を作らない。期は属性だけ。
     * DB に書き込むのは 2 ページ目の「登録」だけ。それまでの入力は、画面の hidden の欄で次のページへ持っていく
     * （最後にすべてをもう一度チェックする）。属性の入力欄は、このテナントの講義の属性の定義（{@code t_attribute_definitions}）から作る。
     *
     * @param user  ログインしている人
     * @param model 画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @GetMapping("/new")
    String newForm(CurrentUser user, Model model) {
        user.require(Permission.LECTURES_EDIT);
        return showMainForm(user.tenant(), new NewLecture("", null, null, "", null), Map.of(), null, model);
    }

    /**
     * 1 ページ目の「次へ」（{@code POST /lectures/new}）。講義コード・講義名をチェックして、2 ページ目（年度と属性）を出す。
     *
     * <p>DB には書き込まない（すでにある講義コードかは SELECT で確かめ、あれば先に進ませない）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（全角は半角にし、テナントのルールで確かめる）
     * @param lectureName 講義名（{@value #NAME_MAX} 文字まで）
     * @param note        備考（なくてもよい。改行を使える）
     * @param fiscalYear  講義の年度（{@value #YEAR_MIN}〜{@value #YEAR_MAX}。2 ページ目の欄）
     * @param params      すべての入力（2 ページ目の属性の欄 {@code attr_01} などを読む）
     * @param model       画面の値を入れるモデル
     * @return 画面のテンプレートの名前（正しくなければ 1 ページ目、正しければ 2 ページ目）
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @PostMapping("/new")
    String next(CurrentUser user, @RequestParam(defaultValue = "") String lectureCode,
            @RequestParam(defaultValue = "") String lectureName, @RequestParam(required = false) String note,
            @RequestParam(defaultValue = "") String fiscalYear,
            @RequestParam Map<String, String> params, Model model) {
        user.require(Permission.LECTURES_EDIT);
        TenantContext tenant = user.tenant();
        NewLecture lecture = NewLecture.of(lectureCode, lectureName, note, fiscalYear);
        // 2 ページ目から戻ってきたときは、入力していた年度と属性を hidden の欄で持っている
        Map<Integer, String> values = attributes.findCatalog(tenant, AttributeTarget.LECTURE).valuesFrom(params);
        Optional<String> error = validateNew(tenant, lecture);
        if (error.isPresent()) {
            return showMainForm(tenant, lecture, values, error.get(), model);
        }
        return showAttributeForm(tenant, lecture, values, null, model);
    }

    /**
     * 2 ページ目の「← 戻る」（{@code POST /lectures/new/back}）。入力したもの（年度・属性も）を残して 1 ページ目を出す。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（全角は半角にし、テナントのルールで確かめる）
     * @param lectureName 講義名（{@value #NAME_MAX} 文字まで）
     * @param note        備考（なくてもよい。改行を使える）
     * @param fiscalYear  講義の年度（{@value #YEAR_MIN}〜{@value #YEAR_MAX}。2 ページ目の欄）
     * @param params      すべての入力（2 ページ目の属性の欄 {@code attr_01} などを読む）
     * @param model       画面の値を入れるモデル
     * @return 画面のテンプレートの名前（1 ページ目）
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @PostMapping("/new/back")
    String back(CurrentUser user, @RequestParam(defaultValue = "") String lectureCode,
            @RequestParam(defaultValue = "") String lectureName, @RequestParam(required = false) String note,
            @RequestParam(defaultValue = "") String fiscalYear,
            @RequestParam Map<String, String> params, Model model) {
        user.require(Permission.LECTURES_EDIT);
        TenantContext tenant = user.tenant();
        Map<Integer, String> values = attributes.findCatalog(tenant, AttributeTarget.LECTURE).valuesFrom(params);
        return showMainForm(tenant, NewLecture.of(lectureCode, lectureName, note, fiscalYear), values, null, model);
    }

    /**
     * 2 ページ目の「登録」（{@code POST /lectures}）。講義と講義の年度・属性を、1 つのトランザクションで登録する。
     *
     * <p>1 ページ目の項目が正しくなければ（そのあいだにほかの人が同じ講義コードを登録したときも）1 ページ目に、
     * 年度・属性が正しくなければ 2 ページ目に戻す。属性を選ばなくても属性の行は作る（年度がこの行にあるため）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（全角は半角にし、テナントのルールで確かめる）
     * @param lectureName 講義名（{@value #NAME_MAX} 文字まで）
     * @param note        備考（なくてもよい。改行を使える）
     * @param fiscalYear  講義の年度（{@value #YEAR_MIN}〜{@value #YEAR_MAX}。2 ページ目の欄）
     * @param params      すべての入力（2 ページ目の属性の欄 {@code attr_01} などを読む）
     * @param model       画面の値を入れるモデル（戻すとき）
     * @param redirect    登録したときのメッセージを渡す
     * @return 登録したら一覧（条件なし）へのリダイレクト、正しくなければ 1 ページ目か 2 ページ目のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @PostMapping
    String create(CurrentUser user, @RequestParam(defaultValue = "") String lectureCode,
            @RequestParam(defaultValue = "") String lectureName, @RequestParam(required = false) String note,
            @RequestParam(defaultValue = "") String fiscalYear,
            @RequestParam Map<String, String> params, Model model, RedirectAttributes redirect) {
        user.require(Permission.LECTURES_EDIT);
        TenantContext tenant = user.tenant();
        NewLecture lecture = NewLecture.of(lectureCode, lectureName, note, fiscalYear);
        Map<Integer, String> values = attributes.findCatalog(tenant, AttributeTarget.LECTURE).valuesFrom(params);
        Optional<String> error = validateNew(tenant, lecture);
        if (error.isPresent()) {
            return showMainForm(tenant, lecture, values, error.get(), model);
        }
        error = validateYear(lecture.year()).or(() -> attributes.validate(tenant, AttributeTarget.LECTURE, values));
        if (error.isPresent()) {
            return showAttributeForm(tenant, lecture, values, error.get(), model);
        }
        if (!lectures.insert(tenant, lecture.code(), lecture.name(), lecture.note(), lecture.year(), values)) {
            return showMainForm(tenant, lecture, values, duplicateError(lecture.code()), model);
        }
        redirect.addFlashAttribute("message", lecture.code() + " を登録しました。");
        // 登録したあとは、一覧のトップ（上部のメニューから開いたときと同じ画面）に戻る
        return "redirect:" + LIST_PATH;
    }

    /**
     * 登録の途中の講義（1 ページ目の項目と、2 ページ目の年度）。入力したままの文字（画面に出し直す）と、チェックに使う値を持つ。
     * year は、数字でないか範囲の外なら null。note は改行を LF にそろえたもの（なければ null）
     */
    private record NewLecture(String code, String name, String note, String yearText, Integer year) {

        static NewLecture of(String code, String name, String note, String yearText) {
            return new NewLecture(FormText.code(code), FormText.clean(name), FormText.note(note), yearText.strip(),
                    parseNumber(yearText, YEAR_MIN, YEAR_MAX));
        }
    }

    // 1 ページ目の項目のチェック。講義コードのルール（使える文字数）はテナントごとに t_tenants.lecture_code_lengths で決める。
    // すでにある講義コード（大文字・小文字だけが違うものも）は、この時点で先に進ませない（SELECT で読むだけ）
    private Optional<String> validateNew(TenantContext tenant, NewLecture lecture) {
        CodeRule rule = codeRules.lectureCode(tenant);
        if (!rule.matches(lecture.code())) {
            return Optional.of("講義コードは" + rule.description() + "で入力してください。");
        }
        if (CodeStart.isSymbol(lecture.code())) {
            return Optional.of(CodeStart.message("講義コード", lecture.code()));
        }
        if (ReservedCodes.contains(lecture.code())) {
            return Optional.of(ReservedCodes.message("講義コード", lecture.code()));
        }
        Optional<String> error = validateName(lecture.name())
                .or(() -> Optional.ofNullable(FormText.noteError(lecture.note())));
        if (error.isEmpty() && lectures.findByCode(tenant, lecture.code()).isPresent()) {
            error = Optional.of(duplicateError(lecture.code()));
        }
        return error;
    }

    private static String duplicateError(String lectureCode) {
        return "講義コード " + lectureCode + " はすでに登録されています。";
    }

    // 1 ページ目（エラーのときと「← 戻る」では、入力したものを残して出し直す。2 ページ目の年度・属性は hidden の欄で持つ）
    private String showMainForm(TenantContext tenant, NewLecture lecture, Map<Integer, String> values, String error,
            Model model) {
        model.addAttribute("lectureCode", lecture.code());
        model.addAttribute("lectureName", lecture.name() == null ? "" : lecture.name());
        model.addAttribute("note", lecture.note());
        model.addAttribute("fiscalYear", lecture.yearText());
        model.addAttribute("values", values);
        model.addAttribute("catalog", attributes.findCatalog(tenant, AttributeTarget.LECTURE));
        model.addAttribute("codeRule", codeRules.lectureCode(tenant));
        model.addAttribute("nameMax", NAME_MAX);
        model.addAttribute("noteMax", FormText.NOTE_MAX);
        model.addAttribute("error", error);
        return "lectures/new";
    }

    // 2 ページ目（年度と属性）。1 ページ目の項目は表示し、hidden の欄で持つ
    private String showAttributeForm(TenantContext tenant, NewLecture lecture, Map<Integer, String> values,
            String error, Model model) {
        model.addAttribute("lecture", lecture);
        model.addAttribute("values", values);
        model.addAttribute("catalog", attributes.findCatalog(tenant, AttributeTarget.LECTURE));
        model.addAttribute("yearMin", YEAR_MIN);
        model.addAttribute("yearMax", YEAR_MAX);
        model.addAttribute("error", error);
        return "lectures/new-attributes";
    }

    /**
     * 講義の CSV ファイルのアップロードの画面を出す（{@code GET /lectures/upload}、流れは {@link CsvUpload}）。
     *
     * <p>1. ファイルの選択 → 2. 内容の確認 →「登録」。DB に書き込むのは「登録」だけで、1 行でもエラーがあれば 1 件も登録しない。
     *
     * @param user  ログインしている人
     * @param model 画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @GetMapping("/upload")
    String uploadForm(CurrentUser user, Model model) {
        user.require(Permission.LECTURES_EDIT);
        return csv.showForm(user.tenant(), List.of(), model);
    }

    /**
     * ファイルを読んでチェックし、エラーがなければ内容の確認の画面を出す（{@code POST /lectures/upload}）。DB には書き込まない。
     *
     * @param user  ログインしている人
     * @param file  アップロードされたファイル（なければ {@code null}）
     * @param model 画面の値を入れるモデル
     * @return 内容の確認の画面のテンプレートの名前。エラーがあれば、エラーを出したファイルの選択の画面
     * @throws IOException ファイルを読めなかったとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @PostMapping("/upload")
    String upload(CurrentUser user, @RequestParam(required = false) MultipartFile file, Model model)
            throws IOException {
        user.require(Permission.LECTURES_EDIT);
        return csv.upload(user.tenant(), file, model);
    }

    /**
     * 内容の確認の画面の「登録」（{@code POST /lectures/upload/register}）。
     *
     * <p>ファイルの文字をもう一度チェックして、すべての講義を 1 つのトランザクションで登録する。
     * チェックのあとで DB が変わって書き込めなければ（同じ講義コードの登録、選択肢の削除による外部キーのエラーなど）、
     * 1 件も登録せず「もう一度アップロードしてください」と出す（自動ではやり直さない）。
     *
     * @param user     ログインしている人
     * @param text     ファイルの文字（確認の画面の hidden の欄 {@code csv}）
     * @param model    画面の値を入れるモデル（エラーのとき）
     * @param redirect 登録したときのメッセージを渡す
     * @return 登録したら一覧へのリダイレクト、エラーがあればファイルの選択の画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @PostMapping("/upload/register")
    String register(CurrentUser user, @RequestParam(name = "csv", defaultValue = "") String text, Model model,
            RedirectAttributes redirect) {
        user.require(Permission.LECTURES_EDIT);
        return csv.register(user.tenant(), text, model, redirect);
    }

    /**
     * テンプレートファイル（見出しと見本の 3 行）をダウンロードさせる（{@code GET /lectures/upload/template}、{@code lectures-template.csv}）。
     *
     * @param user     ログインしている人
     * @param response 応答
     * @throws IOException 書き込めなかったとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @GetMapping("/upload/template")
    void template(CurrentUser user, HttpServletResponse response) throws IOException {
        user.require(Permission.LECTURES_EDIT);
        csv.writeTemplate(user.tenant(), response);
    }

    /**
     * 講義名・備考と、講義の年度・属性を変える（{@code POST /lectures/{講義コード}}）。管理者・事務職員だけ（教員は担当の講義でもできない）。
     *
     * <p>履修者がいる講義の年度は変えられない（履修が外部キーで講義の年度を指しているため。先に履修者を削除してもらう）。
     * 今の値から変えていない属性は確かめない（今の組み合わせが属性の木にない講義でも、講義名などを変えられるように）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード（URL。変えられない）
     * @param lectureName 講義名
     * @param note        備考（なくてもよい。改行を使える）
     * @param fiscalYear  講義の年度
     * @param params      すべての入力（属性の欄 {@code attr_01} などを読む）
     * @param redirect    結果のメッセージを渡す
     * @return 講義の詳細へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     * @throws NotFoundException その講義がないとき
     */
    @PostMapping("/{lectureCode}")
    String update(CurrentUser user, @PathVariable String lectureCode, @RequestParam String lectureName,
            @RequestParam(required = false) String note, @RequestParam(defaultValue = "") String fiscalYear,
            @RequestParam Map<String, String> params,
            RedirectAttributes redirect) {
        user.require(Permission.LECTURES_EDIT);
        TenantContext tenant = user.tenant();
        LectureRow current = lectures.findByCode(tenant, lectureCode).orElseThrow(NotFoundException::new);
        String name = FormText.clean(lectureName);
        String cleanNote = FormText.note(note);
        Integer year = parseNumber(fiscalYear, YEAR_MIN, YEAR_MAX);
        Map<Integer, String> values = attributes.findCatalog(tenant, AttributeTarget.LECTURE).valuesFrom(params);
        Optional<String> error = validateInfo(tenant, name, year, values, AttributeCatalog.valuesOf(current.attrs()))
                .or(() -> Optional.ofNullable(FormText.noteError(cleanNote)));
        if (error.isEmpty()) {
            error = switch (lectures.update(tenant, lectureCode, name, cleanNote, year, values)) {
                case UPDATED -> Optional.empty();
                case NOT_FOUND -> throw new NotFoundException();
                case YEAR_IN_USE -> Optional.of("履修者がいるため、年度は変えられません。年度を変えるときは、先に履修者を削除してください。");
            };
        }
        redirect.addFlashAttribute("message", error.orElse("講義の情報を変更しました。"));
        return "redirect:/lectures/{lectureCode}";
    }

    /**
     * 講義を削除する（{@code POST /lectures/{講義コード}/delete}、講義担当と講義の属性もいっしょに）。管理者・事務職員だけ。
     *
     * <p>履修者か実施日・時限があれば削除しない（先に消してもらう）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード
     * @param request     今のリクエスト（削除したあと、同じ条件の一覧へ戻す）
     * @param redirect    結果のメッセージを渡す
     * @return 削除したら一覧へのリダイレクト、削除しなければ詳細の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     * @throws NotFoundException その講義がないとき
     */
    @PostMapping("/{lectureCode}/delete")
    String remove(CurrentUser user, @PathVariable String lectureCode, HttpServletRequest request,
            RedirectAttributes redirect) {
        user.require(Permission.LECTURES_EDIT);
        return switch (lectures.remove(user.tenant(), lectureCode)) {
            case REMOVED -> {
                redirect.addFlashAttribute("message", lectureCode + " を削除しました。");
                // 削除したあとは、最後に表示した一覧と同じ条件の一覧へ
                yield "redirect:" + ListReturn.url(request, LIST_PATH);
            }
            case NOT_FOUND -> throw new NotFoundException();
            case IN_USE -> {
                redirect.addFlashAttribute("message", lectureCode
                        + " は履修者か実施日・時限があるため、削除できません。先に実施日・時限と履修者を削除してください。");
                yield "redirect:/lectures/{lectureCode}";
            }
        };
    }

    // 講義名・年度と属性のチェック（詳細の画面での変更）。今の属性（current）から変えていない属性は確かめない
    // （属性の木からノードが消えたなどで、今の組み合わせが木にない講義でも、講義名などを変えられるように）
    private Optional<String> validateInfo(TenantContext tenant, String name, Integer year,
            Map<Integer, String> values, Map<Integer, String> current) {
        return validateName(name).or(() -> validateYear(year))
                .or(() -> attributes.validate(tenant, AttributeTarget.LECTURE, values, current));
    }

    /**
     * 講義名を確かめる（登録の 1 ページ目と変更、CSV ファイルのアップロードで同じ）。
     *
     * @param name 講義名（前後の空白を除いたもの）
     * @return 問題がなければ空、あれば画面に出す理由
     */
    static Optional<String> validateName(String name) {
        if (!FormText.required(name, NAME_MAX)) {
            return Optional.of("講義名を入力してください（" + NAME_MAX + " 文字まで）。");
        }
        return FormText.hasControl(name) ? Optional.of(FormText.controlMessage("講義名")) : Optional.empty();
    }

    /**
     * 講義の年度を確かめる（登録の 2 ページ目と変更、CSV ファイルのアップロードで同じ）。
     *
     * @param year 年度（{@link #parseNumber} で読んだもの。数字でないか範囲の外なら {@code null}）
     * @return 問題がなければ空、あれば画面に出す理由
     */
    static Optional<String> validateYear(Integer year) {
        return year != null ? Optional.empty()
                : Optional.of("年度は " + YEAR_MIN + "〜" + YEAR_MAX + " の数字で入力してください。");
    }

    /**
     * 講義の詳細の画面を出す（{@code GET /lectures/{講義コード}}）。
     *
     * <p>講義の情報（変更の欄は講義を編集できる立場だけ）、講義担当、履修者と出席率、実施日・時限を出す。
     * 講義担当の候補は、検索したとき（{@code iq}）だけ読む（一度に 50 人まで）。
     * 今の属性が講義の属性と合わない履修者には注意を出す（履修はそのまま）。
     * 実施日・時限の一覧は 1 か月ごとに出す（{@link PeriodMonths}。月は {@code pm} で選ぶ）。
     *
     * @param user              ログインしている人
     * @param lectureCode       講義コード（大文字・小文字は区別しない）
     * @param instructorKeyword 講義担当に追加する教員を探すキーワード（{@code iq}。講義担当者を操作できる役割だけが使う）
     * @param periodMonth       実施日・時限の一覧に出す月（{@code pm}。{@code 2026-10} の形。なければ今日の月など）
     * @param model             画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws NotFoundException 講義がないとき、扱えない講義のとき（他のテナントの講義も、存在しないものとして 404）
     */
    @GetMapping("/{lectureCode}")
    String detail(CurrentUser user, @PathVariable String lectureCode,
            @RequestParam(name = "iq", required = false) String instructorKeyword,
            @RequestParam(name = "pm", required = false) String periodMonth, Model model) {
        TenantContext tenant = user.tenant();
        // 他のテナントの講義も、管理できない講義も、存在しないものとして 404 にする
        LectureGuard.LectureAccess access = guard.requireView(user, lectureCode);
        LectureRow lecture = access.lecture();
        // 実施日・時限と履修者の追加・削除、出席の CSV は、変えられる講義だけ（見るだけの講義では欄を出さない）
        model.addAttribute("canEditAttendance", access.editable());
        // 出席データのダウンロードは、見るだけの講義でも出す（レベル 4 の担当以外の講義。レベル 6 は出さない。2026-12-04）
        model.addAttribute("canDownloadAttendance", access.downloadable());
        // 講義担当の追加・削除は、役割に「講義担当者を操作できる」がある人（この講義は見られるので、そのまま操作できる）
        boolean manager = user.can(Permission.INSTRUCTORS_ASSIGN);
        String iq = manager && instructorKeyword != null ? SearchKeyword.of(instructorKeyword) : "";
        // 1 件多く読んで、上限を超えたかどうかを知る
        List<UserItem> candidates = iq.isEmpty() ? List.of()
                : instructors.searchCandidates(tenant, lecture.lectureCode(), iq, lectureLimits.instructors().maxSearchResults() + 1);
        model.addAttribute("lecture", lecture);
        // 備考は、講義を見られる人ならだれでも見られる（変えられるのは講義の情報を変えられる人だけ）
        model.addAttribute("note", lectures.findNote(tenant, lecture.lectureCode()));
        model.addAttribute("noteMax", FormText.NOTE_MAX);
        model.addAttribute("catalog", attributes.findCatalog(tenant, AttributeTarget.LECTURE));
        model.addAttribute("canManageInstructors", manager);
        // 講義の情報の変更と講義の削除は、講義・学生の追加・変更・削除ができる立場（管理者・事務職員）だけ
        model.addAttribute("canEditLecture", user.can(Permission.LECTURES_EDIT));
        model.addAttribute("nameMax", NAME_MAX);
        model.addAttribute("yearMin", YEAR_MIN);
        model.addAttribute("yearMax", YEAR_MAX);
        model.addAttribute("instructors", instructors.findInstructors(tenant, lecture.lectureCode()));
        model.addAttribute("iq", iq);
        model.addAttribute("candidates", candidates.stream().limit(lectureLimits.instructors().maxSearchResults()).toList());
        model.addAttribute("moreCandidates", candidates.size() > lectureLimits.instructors().maxSearchResults());
        model.addAttribute("maxCandidates", lectureLimits.instructors().maxSearchResults());
        model.addAttribute("maxInstructorsPerAdd", lectureLimits.instructors().maxAdd());
        model.addAttribute("students", students.findStudents(tenant, lecture.lectureCode()));
        // 今の属性が講義の属性と合わない履修者（注意を出すだけで、履修はそのまま）
        model.addAttribute("mismatchedStudents", students.findMismatchedStudents(tenant, lecture.lectureCode()));
        model.addAttribute("maxStudentsPerAdd", lectureLimits.students().maxAdd());
        // 実施日・時限の一覧は 1 か月ごと（「← 前の月」「次の月 →」で切り替える）
        PeriodMonths months = PeriodMonths.of(periods.findPeriods(tenant, lecture.lectureCode()), PeriodMonths.parse(periodMonth),
                () -> calendar.today(tenant));
        model.addAttribute("periodMonths", months);
        model.addAttribute("periods", months.periods());
        // 時限の最大番号（t_tenants.lecture_period_max_value）。コマ数の上下矢印の上限に使う（lecture-periods.js）
        model.addAttribute("periodMax", periodRules.maxPeriodNo(tenant));
        return "lectures/detail";
    }

    /**
     * 講義担当を追加する（{@code POST /lectures/{講義コード}/instructors}）。
     *
     * <p>役割に「講義担当者を操作できる」がある人が、見られる講義でできる（{@link LectureGuard#requireInstructorManage}）。
     * 一度に {@code ams.lectures.instructors.max-add}（今は 100）名まで。講義を担当することができる立場で、まだ担当でないユーザーだけを追加する。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード
     * @param userIds     ユーザー ID（検索結果のチェック〈1 人 1 つ〉と、まとめて追加の欄〈改行・空白・カンマ区切り〉のどちらからも来る）
     * @param iq          検索から追加したときのキーワード（追加のあとも同じ検索結果に戻す）
     * @param redirect    結果のメッセージを渡す
     * @return 講義の詳細へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 役割に「講義担当者を操作できる」がないとき
     * @throws NotFoundException その講義がないとき、見られない講義のとき
     */
    @PostMapping("/{lectureCode}/instructors")
    String addInstructors(CurrentUser user, @PathVariable String lectureCode,
            @RequestParam(name = "userIds", required = false) List<String> userIds,
            @RequestParam(name = "iq", required = false) String iq, RedirectAttributes redirect) {
        // 講義担当者を操作できる役割で、見られる講義だけ（見られない講義は 404）
        String code = guard.requireInstructorManage(user, lectureCode).lectureCode();
        if (iq != null && !iq.isBlank()) {
            redirect.addAttribute("iq", iq.strip());
        }
        List<String> ids = userIds == null ? List.of()
                : parseCodes(String.join(" ", userIds));
        if (ids.isEmpty()) {
            redirect.addFlashAttribute("message", "追加する教員を選ぶか、ユーザー ID を入力してください。");
            return "redirect:/lectures/{lectureCode}";
        }
        if (ids.size() > lectureLimits.instructors().maxAdd()) {
            redirect.addFlashAttribute("message", "一度に追加できるのは " + lectureLimits.instructors().maxAdd() + " 名までです。");
            return "redirect:/lectures/{lectureCode}";
        }
        AddResult result = instructors.add(user.tenant(), code, ids);
        StringBuilder message = new StringBuilder(result.added() + " 名を講義担当に追加しました。");
        if (!result.alreadyEnrolled().isEmpty()) {
            message.append(" すでに担当：").append(String.join("、", result.alreadyEnrolled())).append("。");
        }
        if (!result.notFound().isEmpty()) {
            message.append(" 見つからない（または講義を担当することができない）ユーザー ID：")
                    .append(String.join("、", result.notFound())).append("。");
        }
        redirect.addFlashAttribute("message", message.toString());
        return "redirect:/lectures/{lectureCode}";
    }

    /**
     * 一覧のチェックボックスで選んだ講義担当を、まとめて削除する（{@code POST /lectures/{講義コード}/instructors/selected/delete}）。
     *
     * @param user        ログインしている人
     * @param lectureCode 講義コード
     * @param userIds     選んだユーザー ID（何も選ばなければ {@code null}）
     * @param redirect    結果のメッセージを渡す
     * @return 講義の詳細へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 役割に「講義担当者を操作できる」がないとき
     * @throws NotFoundException その講義がないとき、見られない講義のとき
     */
    @PostMapping("/{lectureCode}/instructors/selected/delete")
    String removeInstructors(CurrentUser user, @PathVariable String lectureCode,
            @RequestParam(name = "userIds", required = false) List<String> userIds, RedirectAttributes redirect) {
        // 講義担当者を操作できる役割で、見られる講義だけ（見られない講義は 404）
        String code = guard.requireInstructorManage(user, lectureCode).lectureCode();
        List<String> ids = BulkDelete.selected(userIds);
        if (ids.isEmpty()) {
            redirect.addFlashAttribute("message", "削除する講義担当を選んでください。");
            return "redirect:/lectures/{lectureCode}";
        }
        BulkDelete result = new BulkDelete();
        for (String id : ids) {
            if (instructors.remove(user.tenant(), code, id)) {
                result.removed();
            } else {
                result.skip(id, "講義担当ではありません。");
            }
        }
        redirect.addFlashAttribute("message", result.message(result.removedCount() + " 名を講義担当から削除しました。"));
        return "redirect:/lectures/{lectureCode}";
    }

    /**
     * 学籍番号のまとめて追加で、履修者を追加する（{@code POST /lectures/{講義コード}/students}、一度に {@code ams.lectures.students.max-add}（今は 500）名まで）。
     *
     * <p>その講義を変えられる人ができる。追加できるのは講義の属性と合う学生だけ。
     * 画面の上（{@code message}）には追加した人数だけを出し、登録できなかったことは、理由ごとに 1 行ずつ
     * 履修者の一覧の下に赤字で出す（{@code studentErrors}）。
     * 「見つからない」と「講義の属性と合わない」を分けて出すのは、すべての学生を見られる立場（{@link Permission#ALL_STUDENTS_VIEW}）だけで、
     * 一般教員には 1 行にまとめ、学籍番号は入力したままの形で出す（担当していない学生がいるかどうかを知らせないため）。
     *
     * @param user         ログインしている人
     * @param lectureCode  講義コード
     * @param studentCodes 学籍番号（改行・空白・カンマ・読点区切り。全角は半角にし、大文字・小文字だけが違う重複は 1 つにする）
     * @param redirect     結果のメッセージを渡す
     * @return 講義の詳細へのリダイレクト
     * @throws NotFoundException 講義がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、変えられない講義のとき
     */
    @PostMapping("/{lectureCode}/students")
    String addStudents(CurrentUser user, @PathVariable String lectureCode, @RequestParam String studentCodes,
            RedirectAttributes redirect) {
        // 講義コードは、URL の文字ではなく DB から読んだコードを使う
        String lecture = guard.requireEdit(user, lectureCode).lectureCode();
        List<String> codes = parseCodes(studentCodes);
        if (codes.isEmpty()) {
            redirect.addFlashAttribute("studentErrors", List.of("追加する学籍番号を入力してください。"));
            return "redirect:/lectures/{lectureCode}";
        }
        if (codes.size() > lectureLimits.students().maxAdd()) {
            redirect.addFlashAttribute("studentErrors", List.of("一度に追加できるのは " + lectureLimits.students().maxAdd()
                    + " 名までです（" + codes.size() + " 名を入力しました）。1 名も登録していません。"));
            return "redirect:/lectures/{lectureCode}";
        }
        // 時限のある講義に足すと、その学生の未入力の行を作るので、未入力の区分が登録されていなければ止める
        if (!periods.findPeriodKeys(user.tenant(), lecture).isEmpty()) {
            Optional<String> missing = unrecorded.missingError(user.tenant(), "1 名も登録していません");
            if (missing.isPresent()) {
                redirect.addFlashAttribute("studentErrors", List.of(missing.get()));
                return "redirect:/lectures/{lectureCode}";
            }
        }
        StudentAddResult result = students.addStudents(user.tenant(), lecture, codes);
        redirect.addFlashAttribute("message", result.added() + " 名を追加しました。");
        List<String> errors = new ArrayList<>();
        if (user.can(Permission.ALL_STUDENTS_VIEW)) {
            addStudentError(errors, result.notFound(), "見つからないため登録できませんでした。");
            addStudentError(errors, result.rejected(), "講義の属性と合わないため登録できませんでした。");
        } else {
            // すべての学生を見られない立場（一般教員）には、いない学生と属性の合わない学生を分けずに 1 行で出す
            // （分けると、担当していない学生がいるかどうかが分かる）。学籍番号は入力したままの形で出す
            // （登録されている形に直すと、大文字・小文字の違いで、いることが分かる）
            addStudentError(errors, codes.stream()
                    .filter(code -> result.notFound().contains(code)
                            || result.rejected().stream().anyMatch(r -> r.equalsIgnoreCase(code)))
                    .toList(), "見つからないか、講義の属性と合わないため登録できませんでした。");
        }
        addStudentError(errors, result.alreadyEnrolled(), "すでに履修しているため登録しませんでした。");
        if (!errors.isEmpty()) {
            redirect.addFlashAttribute("studentErrors", errors);
        }
        return "redirect:/lectures/{lectureCode}";
    }

    // 「学籍番号 A, B は、（理由）」の 1 行。該当がなければ足さない
    private static void addStudentError(List<String> errors, List<String> studentCodes, String reason) {
        if (!studentCodes.isEmpty()) {
            errors.add("学籍番号 " + String.join(", ", studentCodes) + " は、" + reason);
        }
    }

    /**
     * 一覧のチェックボックスで選んだ履修者を、まとめて削除する（{@code POST /lectures/{講義コード}/students/selected/delete}）。
     *
     * <p>出席を入力済みの学生は削除せず、履修者の一覧の下に赤字で出す（追加のときと同じ {@code studentErrors}）。
     *
     * @param user         ログインしている人
     * @param lectureCode  講義コード
     * @param studentCodes 選んだ学籍番号（何も選ばなければ {@code null}）
     * @param redirect     結果のメッセージを渡す
     * @return 講義の詳細へのリダイレクト
     * @throws NotFoundException 講義がないとき、扱えない講義のとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 見られるが、変えられない講義のとき
     */
    @PostMapping("/{lectureCode}/students/selected/delete")
    String removeStudents(CurrentUser user, @PathVariable String lectureCode,
            @RequestParam(name = "studentCodes", required = false) List<String> studentCodes,
            RedirectAttributes redirect) {
        // 講義コードは、URL の文字ではなく DB から読んだコードを使う
        String lecture = guard.requireEdit(user, lectureCode).lectureCode();
        List<String> codes = BulkDelete.selected(studentCodes);
        if (codes.isEmpty()) {
            redirect.addFlashAttribute("studentErrors", List.of("削除する履修者を選んでください。"));
            return "redirect:/lectures/{lectureCode}";
        }
        BulkDelete result = new BulkDelete();
        for (String code : codes) {
            switch (students.removeStudent(user.tenant(), lecture, code)) {
                case REMOVED -> result.removed();
                case NOT_ENROLLED -> result.skip(code, "履修者ではありません。");
                case HAS_ATTENDANCE -> result.skip(code, "出席を入力済みのため、削除できませんでした。");
            }
        }
        redirect.addFlashAttribute("message", result.removedCount() + " 名を履修者から削除しました。");
        List<String> errors = result.errors().stream().map(e -> "学籍番号 " + e).toList();
        if (!errors.isEmpty()) {
            redirect.addFlashAttribute("studentErrors", errors);
        }
        return "redirect:/lectures/{lectureCode}";
    }

    // 改行・空白・カンマ・読点で区切った学籍番号・ユーザー ID。
    // 全角の英数字・記号・空白は半角にしてから区切る（NFKC。例：「Ｓ０１」→「S01」、全角の空白も区切りになる）。
    // 重複は、大文字・小文字を区別せずに 1 つにする（最初に書いたものを残す）
    private static List<String> parseCodes(String text) {
        Map<String, String> codes = new LinkedHashMap<>();
        Arrays.stream(Normalizer.normalize(text, Normalizer.Form.NFKC).split("[\\s,、]+"))
                .map(String::strip)
                .filter(code -> !code.isEmpty())
                .forEach(code -> codes.putIfAbsent(code.toLowerCase(Locale.ROOT), code));
        return List.copyOf(codes.values());
    }

    /**
     * 入力された数を読む。
     *
     * @param value 入力された文字
     * @param min   最小
     * @param max   最大
     * @return {@code min}〜{@code max} の整数。数でないとき、範囲の外のときは {@code null}
     */
    static Integer parseNumber(String value, int min, int max) {
        try {
            int number = Integer.parseInt(value.strip());
            return number >= min && number <= max ? number : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
