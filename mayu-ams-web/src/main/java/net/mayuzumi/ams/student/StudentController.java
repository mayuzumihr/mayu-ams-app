package net.mayuzumi.ams.student;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import net.mayuzumi.ams.attribute.AttributeMatch;
import net.mayuzumi.ams.attribute.AttributeRepository;
import net.mayuzumi.ams.attribute.AttributeTarget;
import net.mayuzumi.ams.tenant.CodeRule;
import net.mayuzumi.ams.tenant.CodeRuleDirectory;
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Permission;
import net.mayuzumi.ams.tenant.TenantCalendar;
import net.mayuzumi.ams.tenant.TenantContext;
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
 * 学生の管理の画面（{@code /students}、教員が講義に登録する対象の学生）。メニューは全員に出す。
 *
 * <p>一覧・詳細は全員が見られる。すべての学生を見られる立場（{@link Permission#ALL_STUDENTS_VIEW}。管理者・事務職員・管理職教員）は
 * すべての学生を、一般教員は担当の講義の履修者だけを見られる（ほかの学生の詳細は 404）。
 * 学生の登録・変更・削除と年度の属性、CSV ファイルのアップロードは、学生を編集できる立場（{@link Permission#STUDENTS_EDIT}。
 * 管理者・事務職員）だけ。ほかは欄を出さず、送ると 403。
 *
 * <p>登録は 2 ページ（1. 基本情報 → 2. 属性情報）。属性の欄は、このテナントの学生の属性の定義から作り、属性の数や意味をコードに書かない。
 */
@Controller
@RequestMapping("/students")
class StudentController {

    private static final String LIST_PATH = "/students";
    /** 姓・名の最大の文字数（{@code t_students} の列の長さ）。 */
    static final int NAME_MAX = 50;
    /** フリガナの最大の文字数（{@code t_students.family_name_kana}・{@code given_name_kana}）。 */
    static final int KANA_MAX = 100;
    /** 年度の最小（年度を管理しないテナントの 0 を入れる画面は、まだ作っていない）。 */
    static final int YEAR_MIN = 2000;
    /** 年度の最大。 */
    static final int YEAR_MAX = 2100;

    private final StudentRepository students;
    private final StudentDirectory directory;
    private final AttributeRepository attributes;
    private final CodeRuleDirectory codeRules;
    private final StudentCsv csv;
    private final TenantCalendar calendar;
    private final RememberedConditions conditionMemory;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param students   学生のリポジトリ
     * @param directory  見られる学生と講義の出席の集計を読む入口（学生の出席の一覧と共通）
     * @param attributes 属性を読むリポジトリ
     * @param codeRules  学籍番号のルールを読む部品
     * @param csv        学生の CSV ファイルの処理
     * @param calendar   ダウンロードの日時を読む部品
     * @param conditionMemory 条件の記憶（一覧の属性の cookie）
     */
    StudentController(StudentRepository students, StudentDirectory directory, AttributeRepository attributes,
            CodeRuleDirectory codeRules, StudentCsv csv, TenantCalendar calendar,
            RememberedConditions conditionMemory) {
        this.students = students;
        this.directory = directory;
        this.attributes = attributes;
        this.codeRules = codeRules;
        this.csv = csv;
        this.calendar = calendar;
        this.conditionMemory = conditionMemory;
    }

    /**
     * 詳細・登録の画面の「← 学生一覧」の戻り先を、すべての画面のモデルに入れる。
     *
     * @param request 今のリクエスト
     * @return 最後に表示した一覧と同じ条件の一覧の URL（{@link ListReturn}）
     */
    @ModelAttribute("listUrl")
    String listUrl(HttpServletRequest request) {
        return ListReturn.url(request, LIST_PATH);
    }

    /**
     * 学生の一覧を出す（{@code GET /students}、1 ページ 50・100・300・1000 行、{@link Paging}）。条件は {@link ListReturn} で覚える。
     *
     * <p>「属性を記憶する」にチェックを入れて絞り込むと、属性を cookie にも覚え、メニューから開き直したときに欄に入れる
     * （{@link RememberedConditions}。一覧は「絞り込む」を押すまで絞り込まない）。
     * <p>学生の属性で絞り込める。条件は同じ年度の 1 行でそろうものだけを一致とし、一覧には条件に合う年度のうちいちばん新しい年度の属性を出す。
     *
     * @param user    ログインしている人（一般教員は担当の講義の履修者だけ）
     * @param params  画面の入力（{@code q}、属性の欄 {@code attr_01} など、{@code page}、{@code size}、{@code remember_attrs}、{@code clear}）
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
        AttributeCatalog catalog = attributes.findCatalog(tenant, AttributeTarget.STUDENT);
        Map<String, String> selected = catalog.columnValuesFrom(params);
        // 覚えた属性（cookie）は、メニューから開いたときに欄に入れるだけで、一覧は絞り込まない。
        // 条件の欄から送ったリクエストには、いつも q（キーワード）がある
        RememberedConditions.ListAttributes remembered = conditionMemory.listAttributes(request, response,
                tenant, RememberedConditions.Menu.STUDENTS, params, params.containsKey("q"), selected,
                catalog::knownColumnValues);
        String keyword = SearchKeyword.of(params.get("q"));
        StudentFilter filter = new StudentFilter(keyword, user.studentViewerId(), remembered.filter());

        Paging paging = Paging.of(request, LIST_PATH, students.count(tenant, filter));
        model.addAttribute("catalog", catalog);
        model.addAttribute("selected", remembered.form());
        model.addAttribute("rememberAttrs", remembered.remember());
        model.addAttribute("q", keyword);
        model.addAttribute("wholeTenant", user.can(Permission.ALL_STUDENTS_VIEW));
        model.addAttribute("canEdit", user.can(Permission.STUDENTS_EDIT));
        paging.addTo(model);
        model.addAttribute("sizeParam", Paging.sizeParam(request));
        model.addAttribute("students", students.find(tenant, filter, paging.offset(), paging.size()));
        model.addAttribute("dataUrl", csv.dataUrl(request));
        return "students/list";
    }

    /**
     * 学生データ（一覧と同じ条件のすべての学生）をダウンロードさせる（{@code GET /students/upload/data}）。管理者・事務職員だけ。
     *
     * <p>列はテンプレートファイルと同じ（{@link StudentCsv#records}。学生 1 人に 1 行で、年度と属性は一覧に出している年度のもの）。
     * 条件は一覧の URL と同じ（{@code q}、学生の属性の欄）で、覚えた属性（cookie）は使わない。ページには分けない。
     * ファイル名は {@code students_{yyyyMMdd-HHmmss}.csv}（日時は DB の {@code NOW()}）。
     * URL を {@code /students/upload/…} にしているのは、学生の詳細の URL（{@code /students/{学籍番号}}）とぶつけないため。
     *
     * @param user     ログインしている人
     * @param params   一覧の条件（{@code q}、学生の属性の欄 {@code attr_01} など）
     * @param response 応答
     * @throws IOException 書き込めなかったとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @GetMapping("/upload/data")
    void download(CurrentUser user, @RequestParam Map<String, String> params, HttpServletResponse response)
            throws IOException {
        user.require(Permission.STUDENTS_EDIT);
        TenantContext tenant = user.tenant();
        AttributeCatalog catalog = attributes.findCatalog(tenant, AttributeTarget.STUDENT);
        StudentFilter filter = new StudentFilter(SearchKeyword.of(params.get("q")), user.studentViewerId(),
                catalog.columnValuesFrom(params));
        csv.writeData(tenant, calendar.downloadTime(tenant),
                csv.records(tenant, students.find(tenant, filter, 0, Integer.MAX_VALUE)), response);
    }

    /**
     * 学生の登録の 1 ページ目を出す（{@code GET /students/new}）。
     *
     * <p>登録は 2 ページ。1 ページ目で学籍番号・氏名・フリガナ・備考（{@code t_students}）を、2 ページ目で最初の年度とその年度の属性を入力する。
     * DB に書き込むのは 2 ページ目の「登録」だけ。それまでの入力は、画面の hidden の欄で次のページへ持っていく
     * （最後にすべてをもう一度チェックする）。属性の入力欄は、このテナントの学生の属性の定義（{@code t_attribute_definitions}）から作る。
     *
     * @param user  ログインしている人
     * @param model 画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @GetMapping("/new")
    String newForm(CurrentUser user, Model model) {
        user.require(Permission.STUDENTS_EDIT);
        return showMainForm(user.tenant(), new StudentRow("", "", "", null, null, null), "", Map.of(), null, model);
    }

    /**
     * 1 ページ目の「次へ」（{@code POST /students/new}）。学籍番号・氏名・フリガナ・備考をチェックして、2 ページ目（年度と属性）を出す。
     *
     * <p>DB には書き込まない（すでにある学籍番号かは SELECT で確かめ、あれば先に進ませない）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号（全角は半角にし、テナントのルールで確かめる）
     * @param familyName     姓（{@value #NAME_MAX} 文字まで）
     * @param givenName      名（{@value #NAME_MAX} 文字まで）
     * @param familyNameKana 姓のフリガナ（なくてもよい。{@value #KANA_MAX} 文字まで）
     * @param givenNameKana  名のフリガナ（なくてもよい。{@value #KANA_MAX} 文字まで）
     * @param note           備考（なくてもよい。改行を使える）
     * @param fiscalYear  最初の年度（{@value #YEAR_MIN}〜{@value #YEAR_MAX}。2 ページ目の欄）
     * @param params      すべての入力（2 ページ目の属性の欄 {@code attr_01} などを読む）
     * @param model       画面の値を入れるモデル
     * @return 画面のテンプレートの名前（正しくなければ 1 ページ目、正しければ 2 ページ目）
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @PostMapping("/new")
    String next(CurrentUser user, @RequestParam(defaultValue = "") String studentCode,
            @RequestParam(defaultValue = "") String familyName, @RequestParam(defaultValue = "") String givenName,
            @RequestParam(required = false) String familyNameKana, @RequestParam(required = false) String givenNameKana,
            @RequestParam(required = false) String note, @RequestParam(defaultValue = "") String fiscalYear,
            @RequestParam Map<String, String> params, Model model) {
        user.require(Permission.STUDENTS_EDIT);
        TenantContext tenant = user.tenant();
        StudentRow student = studentFrom(studentCode, familyName, givenName, familyNameKana, givenNameKana, note);
        // 2 ページ目から戻ってきたときは、入力していた年度と属性を hidden の欄で持っている
        Map<Integer, String> values = attributes.findCatalog(tenant, AttributeTarget.STUDENT).valuesFrom(params);
        Optional<String> error = validateNew(tenant, student);
        if (error.isPresent()) {
            return showMainForm(tenant, student, fiscalYear.strip(), values, error.get(), model);
        }
        return showAttributeForm(tenant, student, fiscalYear.strip(), values, null, model);
    }

    /**
     * 2 ページ目の「← 戻る」（{@code POST /students/new/back}）。入力したもの（年度・属性も）を残して 1 ページ目を出す。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号（全角は半角にし、テナントのルールで確かめる）
     * @param familyName     姓（{@value #NAME_MAX} 文字まで）
     * @param givenName      名（{@value #NAME_MAX} 文字まで）
     * @param familyNameKana 姓のフリガナ（なくてもよい。{@value #KANA_MAX} 文字まで）
     * @param givenNameKana  名のフリガナ（なくてもよい。{@value #KANA_MAX} 文字まで）
     * @param note           備考（なくてもよい。改行を使える）
     * @param fiscalYear  最初の年度（{@value #YEAR_MIN}〜{@value #YEAR_MAX}。2 ページ目の欄）
     * @param params      すべての入力（2 ページ目の属性の欄 {@code attr_01} などを読む）
     * @param model       画面の値を入れるモデル
     * @return 画面のテンプレートの名前（1 ページ目）
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @PostMapping("/new/back")
    String back(CurrentUser user, @RequestParam(defaultValue = "") String studentCode,
            @RequestParam(defaultValue = "") String familyName, @RequestParam(defaultValue = "") String givenName,
            @RequestParam(required = false) String familyNameKana, @RequestParam(required = false) String givenNameKana,
            @RequestParam(required = false) String note, @RequestParam(defaultValue = "") String fiscalYear,
            @RequestParam Map<String, String> params, Model model) {
        user.require(Permission.STUDENTS_EDIT);
        TenantContext tenant = user.tenant();
        Map<Integer, String> values = attributes.findCatalog(tenant, AttributeTarget.STUDENT).valuesFrom(params);
        return showMainForm(tenant, studentFrom(studentCode, familyName, givenName, familyNameKana, givenNameKana, note), fiscalYear.strip(),
                values, null, model);
    }

    /**
     * 2 ページ目の「登録」（{@code POST /students}）。学生と最初の年度の属性を、1 つのトランザクションで登録する。
     *
     * <p>1 ページ目の項目が正しくなければ（そのあいだにほかの人が同じ学籍番号を登録したときも）1 ページ目に、
     * 年度・属性が正しくなければ 2 ページ目に戻す。年度は必須、属性は選ばなければ NULL。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号（全角は半角にし、テナントのルールで確かめる）
     * @param familyName     姓（{@value #NAME_MAX} 文字まで）
     * @param givenName      名（{@value #NAME_MAX} 文字まで）
     * @param familyNameKana 姓のフリガナ（なくてもよい。{@value #KANA_MAX} 文字まで）
     * @param givenNameKana  名のフリガナ（なくてもよい。{@value #KANA_MAX} 文字まで）
     * @param note           備考（なくてもよい。改行を使える）
     * @param fiscalYear  最初の年度（{@value #YEAR_MIN}〜{@value #YEAR_MAX}。2 ページ目の欄）
     * @param params      すべての入力（2 ページ目の属性の欄 {@code attr_01} などを読む）
     * @param model       画面の値を入れるモデル（戻すとき）
     * @param redirect    登録したときのメッセージを渡す
     * @return 登録したら一覧（条件なし）へのリダイレクト、正しくなければ 1 ページ目か 2 ページ目のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @PostMapping
    String create(CurrentUser user, @RequestParam(defaultValue = "") String studentCode,
            @RequestParam(defaultValue = "") String familyName, @RequestParam(defaultValue = "") String givenName,
            @RequestParam(required = false) String familyNameKana, @RequestParam(required = false) String givenNameKana,
            @RequestParam(required = false) String note, @RequestParam(defaultValue = "") String fiscalYear,
            @RequestParam Map<String, String> params, Model model, RedirectAttributes redirect) {
        user.require(Permission.STUDENTS_EDIT);
        TenantContext tenant = user.tenant();
        StudentRow student = studentFrom(studentCode, familyName, givenName, familyNameKana, givenNameKana, note);
        Map<Integer, String> values = attributes.findCatalog(tenant, AttributeTarget.STUDENT).valuesFrom(params);
        Optional<String> error = validateNew(tenant, student);
        if (error.isPresent()) {
            return showMainForm(tenant, student, fiscalYear.strip(), values, error.get(), model);
        }
        Integer year = parseYear(fiscalYear);
        error = year == null ? Optional.of(yearError()) : attributes.validate(tenant, AttributeTarget.STUDENT, values);
        if (error.isPresent()) {
            return showAttributeForm(tenant, student, fiscalYear.strip(), values, error.get(), model);
        }
        if (!students.insert(tenant, student, year, values)) {
            return showMainForm(tenant, student, fiscalYear.strip(), values, duplicateError(student.studentCode()),
                    model);
        }
        redirect.addFlashAttribute("message", student.studentCode() + " を登録しました。");
        // 登録したあとは、一覧のトップ（上部のメニューから開いたときと同じ画面）に戻る
        return "redirect:" + LIST_PATH;
    }

    private static StudentRow studentFrom(String studentCode, String familyName, String givenName,
            String familyNameKana, String givenNameKana, String note) {
        return new StudentRow(FormText.code(studentCode), FormText.clean(familyName), FormText.clean(givenName),
                FormText.clean(familyNameKana), FormText.clean(givenNameKana), FormText.note(note));
    }

    // 1 ページ目の項目のチェック。学籍番号のルール（使える文字数）はテナントごとに t_tenants.student_code_lengths で決める。
    // すでにある学籍番号（大文字・小文字だけが違うものも）は、この時点で先に進ませない（SELECT で読むだけ）
    private Optional<String> validateNew(TenantContext tenant, StudentRow student) {
        CodeRule rule = codeRules.studentCode(tenant);
        if (!rule.matches(student.studentCode())) {
            return Optional.of("学籍番号は" + rule.description() + "で入力してください。");
        }
        if (CodeStart.isSymbol(student.studentCode())) {
            return Optional.of(CodeStart.message("学籍番号", student.studentCode()));
        }
        if (ReservedCodes.contains(student.studentCode())) {
            return Optional.of(ReservedCodes.message("学籍番号", student.studentCode()));
        }
        Optional<String> error = validateFields(student);
        if (error.isEmpty() && students.findByCode(tenant, student.studentCode()).isPresent()) {
            error = Optional.of(duplicateError(student.studentCode()));
        }
        return error;
    }

    private static String duplicateError(String studentCode) {
        return "学籍番号 " + studentCode + " はすでに登録されています。";
    }

    // 1 ページ目（エラーのときと「← 戻る」では、入力したものを残して出し直す。2 ページ目の年度・属性は hidden の欄で持つ）
    private String showMainForm(TenantContext tenant, StudentRow student, String fiscalYear,
            Map<Integer, String> values, String error, Model model) {
        model.addAttribute("student", student);
        model.addAttribute("fiscalYear", fiscalYear);
        model.addAttribute("values", values);
        model.addAttribute("catalog", attributes.findCatalog(tenant, AttributeTarget.STUDENT));
        model.addAttribute("codeRule", codeRules.studentCode(tenant));
        model.addAttribute("nameMax", NAME_MAX);
        model.addAttribute("kanaMax", KANA_MAX);
        model.addAttribute("noteMax", FormText.NOTE_MAX);
        model.addAttribute("error", error);
        return "students/new";
    }

    // 2 ページ目（年度と属性）。1 ページ目の項目は表示し、hidden の欄で持つ
    private String showAttributeForm(TenantContext tenant, StudentRow student, String fiscalYear,
            Map<Integer, String> values, String error, Model model) {
        model.addAttribute("student", student);
        model.addAttribute("fiscalYear", fiscalYear);
        model.addAttribute("values", values);
        model.addAttribute("catalog", attributes.findCatalog(tenant, AttributeTarget.STUDENT));
        model.addAttribute("yearMin", YEAR_MIN);
        model.addAttribute("yearMax", YEAR_MAX);
        model.addAttribute("error", error);
        return "students/new-attributes";
    }

    /**
     * 学生の CSV ファイルのアップロードの画面を出す（{@code GET /students/upload}、流れは {@link CsvUpload}）。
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
        user.require(Permission.STUDENTS_EDIT);
        return csv.showForm(user.tenant(), List.of(), model);
    }

    /**
     * ファイルを読んでチェックし、エラーがなければ内容の確認の画面を出す（{@code POST /students/upload}）。DB には書き込まない。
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
        user.require(Permission.STUDENTS_EDIT);
        return csv.upload(user.tenant(), file, model);
    }

    /**
     * 内容の確認の画面の「登録」（{@code POST /students/upload/register}）。
     *
     * <p>ファイルの文字をもう一度チェックして、すべての学生を 1 つのトランザクションで登録する。
     * チェックのあとで DB が変わって書き込めなければ（同じ学籍番号の登録、選択肢の削除による外部キーのエラーなど）、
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
        user.require(Permission.STUDENTS_EDIT);
        return csv.register(user.tenant(), text, model, redirect);
    }

    /**
     * テンプレートファイル（見出しと見本の 3 行）をダウンロードさせる（{@code GET /students/upload/template}、{@code students-template.csv}）。
     *
     * @param user     ログインしている人
     * @param response 応答
     * @throws IOException 書き込めなかったとき
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     */
    @GetMapping("/upload/template")
    void template(CurrentUser user, HttpServletResponse response) throws IOException {
        user.require(Permission.STUDENTS_EDIT);
        csv.writeTemplate(user.tenant(), response);
    }

    /**
     * 学生の詳細の画面を出す（{@code GET /students/{学籍番号}}）。
     *
     * <p>年度ごとの属性と、履修している講義（一般教員には担当の講義だけ）と、その出席率を出す。
     * 学生の今の属性と合わない講義には注意を出す（数えるのは画面に出している講義だけ。履修はそのまま）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号（大文字・小文字は区別しない）
     * @param model       画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws NotFoundException その学生がいないとき、見られない学生のとき（存在を知らせない）
     */
    @GetMapping("/{studentCode}")
    String detail(CurrentUser user, @PathVariable String studentCode, Model model) {
        TenantContext tenant = user.tenant();
        // 見られない学生は、存在しないものとして 404 にする
        StudentRow student = directory.findVisible(tenant, studentCode, user.studentViewerId())
                .orElseThrow(NotFoundException::new);
        AttributeCatalog catalog = attributes.findCatalog(tenant, AttributeTarget.STUDENT);
        model.addAttribute("student", student);
        model.addAttribute("nameMax", NAME_MAX);
        model.addAttribute("kanaMax", KANA_MAX);
        model.addAttribute("noteMax", FormText.NOTE_MAX);
        model.addAttribute("catalog", catalog);
        model.addAttribute("lectureCatalog", attributes.findCatalog(tenant, AttributeTarget.LECTURE));
        model.addAttribute("years", students.findYears(tenant, studentCode));
        // 担当以外の講義を見られない立場には、担当の講義だけを出す。
        // 学生の範囲（studentViewerId）ではなく講義の範囲（lectureViewerId）で絞る
        // （すべての学生を見られても、担当以外の講義の名前と出席率は出さないため）
        List<StudentLecture> lectures = directory.findLectures(tenant, student.studentCode(), user.lectureViewerId());
        model.addAttribute("lectures", lectures);
        // 学生の今の属性が講義の属性と合わない講義（注意を出すだけで、履修はそのまま）。
        // 数は、画面に出している講義（一般教員には担当の講義だけ）の中で数える
        Set<String> mismatched = students.findMismatchedLectures(tenant, studentCode,
                AttributeMatch.columns(attributes.findDefinitions(tenant, AttributeTarget.LECTURE),
                        attributes.findDefinitions(tenant, AttributeTarget.STUDENT)));
        model.addAttribute("mismatchedLectures", mismatched);
        model.addAttribute("mismatchedLectureCount",
                lectures.stream().filter(l -> mismatched.contains(l.lectureCode())).count());
        model.addAttribute("canEdit", user.can(Permission.STUDENTS_EDIT));
        // 出席の一覧のボタンの名前（担当の講義の出席を変えられる立場なら「…で入力」）
        model.addAttribute("canInputAttendance", user.can(Permission.OWN_LECTURES_EDIT));
        return "students/detail";
    }

    /**
     * 学生の氏名・フリガナ・備考を変える（{@code POST /students/{学籍番号}}、学籍番号は変えられない）。
     *
     * @param user           ログインしている人
     * @param studentCode    学籍番号（URL）
     * @param familyName     姓
     * @param givenName      名
     * @param familyNameKana 姓のフリガナ（なくてもよい）
     * @param givenNameKana  名のフリガナ（なくてもよい）
     * @param note           備考（なくてもよい。改行を使える）
     * @param redirect       結果のメッセージを渡す
     * @return 詳細の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     * @throws NotFoundException その学生がいないとき
     */
    @PostMapping("/{studentCode}")
    String update(CurrentUser user, @PathVariable String studentCode, @RequestParam String familyName,
            @RequestParam String givenName, @RequestParam(required = false) String familyNameKana,
            @RequestParam(required = false) String givenNameKana, @RequestParam(required = false) String note,
            RedirectAttributes redirect) {
        user.require(Permission.STUDENTS_EDIT);
        students.findByCode(user.tenant(), studentCode).orElseThrow(NotFoundException::new);
        StudentRow student = studentFrom(studentCode, familyName, givenName, familyNameKana, givenNameKana, note);
        Optional<String> error = validateFields(student);
        if (error.isEmpty()) {
            students.update(user.tenant(), student);
        }
        redirect.addFlashAttribute("message", error.orElse("基本情報を変更しました。"));
        return "redirect:/students/{studentCode}";
    }

    /**
     * 学生を削除する（{@code POST /students/{学籍番号}/delete}、年度の属性もいっしょに）。
     *
     * <p>履修している講義がある学生は削除しない（先に講義の履修者から削除してもらう）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号
     * @param request     今のリクエスト（削除したあと、同じ条件の一覧へ戻す）
     * @param redirect    結果のメッセージを渡す
     * @return 削除したら一覧へのリダイレクト、削除しなければ詳細の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     * @throws NotFoundException その学生がいないとき
     */
    @PostMapping("/{studentCode}/delete")
    String remove(CurrentUser user, @PathVariable String studentCode, HttpServletRequest request,
            RedirectAttributes redirect) {
        user.require(Permission.STUDENTS_EDIT);
        return switch (students.remove(user.tenant(), studentCode)) {
            case REMOVED -> {
                redirect.addFlashAttribute("message", studentCode + " を削除しました。");
                // 削除したあとは、最後に表示した一覧と同じ条件の一覧へ
                yield "redirect:" + ListReturn.url(request, LIST_PATH);
            }
            case NOT_FOUND -> throw new NotFoundException();
            case ENROLLED -> {
                redirect.addFlashAttribute("message",
                        studentCode + " は履修している講義があるため、削除できません。先に講義の履修者から削除してください。");
                yield "redirect:/students/{studentCode}";
            }
        };
    }

    /**
     * ある年度の属性を保存する（{@code POST /students/{学籍番号}/years}、なければ追加、あれば置き換え）。
     *
     * <p>すでにある年度なら、今の属性から変えていない属性は確かめない（今の組み合わせが属性の木にない学生でも、ほかの属性を変えられるように）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号
     * @param fiscalYear  年度（{@value #YEAR_MIN}〜{@value #YEAR_MAX}）
     * @param params      すべての入力（属性の欄 {@code attr_01} などを読む）
     * @param redirect    結果のメッセージを渡す
     * @return 詳細の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     * @throws NotFoundException その学生がいないとき
     */
    @PostMapping("/{studentCode}/years")
    String saveYear(CurrentUser user, @PathVariable String studentCode, @RequestParam String fiscalYear,
            @RequestParam Map<String, String> params, RedirectAttributes redirect) {
        user.require(Permission.STUDENTS_EDIT);
        TenantContext tenant = user.tenant();
        students.findByCode(tenant, studentCode).orElseThrow(NotFoundException::new);
        Integer year = parseYear(fiscalYear);
        if (year == null) {
            redirect.addFlashAttribute("message", yearError());
            return "redirect:/students/{studentCode}";
        }
        Map<Integer, String> values = attributes.findCatalog(tenant, AttributeTarget.STUDENT).valuesFrom(params);
        // すでにある年度なら、今の属性から変えていない属性は確かめない（今の組み合わせが属性の木にない学生でも、ほかの属性を変えられるように）
        Map<Integer, String> current = students.findYears(tenant, studentCode).stream()
                .filter(y -> y.fiscalYear() == year)
                .findFirst()
                .map(y -> AttributeCatalog.valuesOf(y.attrs()))
                .orElse(Map.of());
        Optional<String> error = attributes.validate(tenant, AttributeTarget.STUDENT, values, current);
        if (error.isPresent()) {
            redirect.addFlashAttribute("message", error.get());
            return "redirect:/students/{studentCode}";
        }
        students.saveYear(tenant, studentCode, year, values);
        redirect.addFlashAttribute("message", year + " 年度の属性を保存しました。");
        return "redirect:/students/{studentCode}";
    }

    /**
     * ある年度の属性を削除する（{@code POST /students/{学籍番号}/years/{年度}/delete}）。
     *
     * <p>その年度の講義を履修していれば削除しない（履修は、外部キーでその年度の学生の属性の行を指している）。
     *
     * @param user        ログインしている人
     * @param studentCode 学籍番号
     * @param fiscalYear  年度
     * @param redirect    結果のメッセージを渡す
     * @return 詳細の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException 講義・学生を編集できない立場のとき
     * @throws NotFoundException その学生がいないとき
     */
    @PostMapping("/{studentCode}/years/{fiscalYear}/delete")
    String removeYear(CurrentUser user, @PathVariable String studentCode, @PathVariable int fiscalYear,
            RedirectAttributes redirect) {
        user.require(Permission.STUDENTS_EDIT);
        students.findByCode(user.tenant(), studentCode).orElseThrow(NotFoundException::new);
        String message = switch (students.removeYear(user.tenant(), studentCode, fiscalYear)) {
            case REMOVED -> fiscalYear + " 年度の属性を削除しました。";
            case NOT_FOUND -> fiscalYear + " 年度の属性はありません。";
            // 履修は、外部キーでその年度の学生の属性の行を指している
            case ENROLLED -> fiscalYear + " 年度の講義を履修しているため、" + fiscalYear
                    + " 年度の属性は削除できません。先に履修を削除してください。";
        };
        redirect.addFlashAttribute("message", message);
        return "redirect:/students/{studentCode}";
    }

    /**
     * 学生の氏名・フリガナ・備考を確かめる（画面の登録・変更と CSV ファイルで同じ）。
     *
     * <p>フリガナの文字は制限しない（ひらがな・カタカナのほか、外国の方のアルファベットなども使える）。
     *
     * @param student 確かめる学生
     * @return 問題がなければ空、あれば画面に出す理由
     */
    static Optional<String> validateFields(StudentRow student) {
        if (!FormText.required(student.familyName(), NAME_MAX) || !FormText.required(student.givenName(), NAME_MAX)) {
            return Optional.of("姓と名を入力してください（それぞれ " + NAME_MAX + " 文字まで）。");
        }
        if (FormText.hasControl(student.familyName()) || FormText.hasControl(student.givenName())) {
            return Optional.of(FormText.controlMessage("氏名"));
        }
        if (!FormText.optional(student.familyNameKana(), KANA_MAX)
                || !FormText.optional(student.givenNameKana(), KANA_MAX)) {
            return Optional.of("フリガナは、それぞれ " + KANA_MAX + " 文字までです。");
        }
        if (FormText.hasControl(student.familyNameKana()) || FormText.hasControl(student.givenNameKana())) {
            return Optional.of(FormText.controlMessage("フリガナ"));
        }
        return Optional.ofNullable(FormText.noteError(student.note()));
    }

    /**
     * 年度が正しくないときの文を返す。
     *
     * @return 画面・CSV のエラーに出す文
     */
    static String yearError() {
        return "年度は " + YEAR_MIN + "〜" + YEAR_MAX + " の数字で入力してください。";
    }

    /**
     * 入力された年度を数にする。
     *
     * @param value 入力された年度
     * @return 年度。数でないとき、{@value #YEAR_MIN}〜{@value #YEAR_MAX} でないときは {@code null}
     */
    static Integer parseYear(String value) {
        try {
            int year = Integer.parseInt(value.strip());
            return year >= YEAR_MIN && year <= YEAR_MAX ? year : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
