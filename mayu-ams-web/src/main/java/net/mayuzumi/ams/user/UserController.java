package net.mayuzumi.ams.user;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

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
import net.mayuzumi.ams.tenant.CurrentUser;
import net.mayuzumi.ams.tenant.Permission;
import net.mayuzumi.ams.tenant.Role;
import net.mayuzumi.ams.tenant.RoleDirectory;
import net.mayuzumi.ams.tenant.TenantCalendar;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.user.UserRepository.CreateResult;
import net.mayuzumi.ams.user.UserRepository.IdentityRow;
import net.mayuzumi.ams.user.UserRepository.IdpItem;
import net.mayuzumi.ams.user.UserRepository.NewIdentity;
import net.mayuzumi.ams.web.BulkDelete;
import net.mayuzumi.ams.web.CodeStart;
import net.mayuzumi.ams.web.CsvUpload;
import net.mayuzumi.ams.web.FormText;
import net.mayuzumi.ams.web.ListReturn;
import net.mayuzumi.ams.web.NotFoundException;
import net.mayuzumi.ams.web.Paging;
import net.mayuzumi.ams.web.ReservedCodes;
import net.mayuzumi.ams.web.SearchKeyword;

/**
 * ユーザーの管理の画面（{@code /users}）。システムを利用するユーザーの一覧・登録・変更・削除と、CSV ファイルのアップロード。
 *
 * <p>扱えるのは、ユーザーを管理できる立場（{@link Permission#USERS_MANAGE}。システム管理者）だけで、ほかは 403。
 * 立場の選択肢は、テナントの立場（{@code t_user_roles}）から作る。
 * ログインできるのは、ID サービスのアカウント（{@code t_user_identities}）を登録したユーザーだけ。
 * 自分自身の立場の変更と削除、今ログインに使っている ID サービスの登録の削除はできない（管理者がいなくならないように）。
 *
 * <p>登録は 2 ページ（1. 基本情報 → 2. 認証情報）。DB に書き込むのは 2 ページ目の「登録」だけで、
 * それまでの入力は画面の hidden の欄で次のページへ持っていく（セッションには入れない）。
 */
@Controller
@RequestMapping("/users")
class UserController {

    private static final String LIST_PATH = "/users";
    /** ユーザー ID の形（半角英数字と "."・"-"・"_" で 30 文字以内）。 */
    static final Pattern USER_ID = Pattern.compile("[A-Za-z0-9._-]{1,30}");
    /** 姓・名の最大の文字数（{@code t_users} の列の長さ）。 */
    static final int NAME_MAX = 50;
    /** フリガナの最大の文字数（{@code t_users.family_name_kana}・{@code given_name_kana}）。 */
    static final int KANA_MAX = 100;
    /** 略称の最大の文字数（{@code t_users.short_name}）。 */
    static final int SHORT_NAME_MAX = 50;
    /** メールアドレスの最大の文字数（{@code t_users.email}）。 */
    static final int EMAIL_MAX = 254;
    /** ID サービスの照合の値の最大の文字数（{@code t_user_identities.match_value}）。 */
    static final int MATCH_VALUE_MAX = 254;
    /** ID サービスのアカウント ID の最大の文字数（{@code t_user_identities.idp_subject}）。 */
    static final int SUBJECT_MAX = 255;
    // 登録の 2 ページ目の、ID サービスのアカウントの欄の名前（idp_GOOGLE など）
    private static final String IDENTITY_PREFIX = "idp_";
    /** メールアドレスを照合に使う ID サービスの、照合の項目の名前（OIDC の email）。 */
    static final String EMAIL_CLAIM = "email";

    private final UserRepository users;
    private final RoleDirectory roles;
    private final UserCsv csv;
    private final TenantCalendar calendar;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param users ユーザーのリポジトリ
     * @param roles テナントの立場を読む部品
     * @param csv      ユーザーの CSV ファイルの処理
     * @param calendar ダウンロードの日時を読む部品
     */
    UserController(UserRepository users, RoleDirectory roles, UserCsv csv, TenantCalendar calendar) {
        this.users = users;
        this.roles = roles;
        this.csv = csv;
        this.calendar = calendar;
    }

    /**
     * 詳細・登録の画面の「← ユーザー一覧」の戻り先を、すべての画面のモデルに入れる。
     *
     * @param request 今のリクエスト
     * @return 最後に表示した一覧と同じ条件の一覧の URL（{@link ListReturn}）
     */
    @ModelAttribute("listUrl")
    String listUrl(HttpServletRequest request) {
        return ListReturn.url(request, LIST_PATH);
    }

    /**
     * ユーザーの一覧を出す（{@code GET /users}、1 ページ 50・100・300・1000 行、{@link Paging}）。条件は {@link ListReturn} で覚える。
     *
     * @param user    ログインしている人
     * @param q       キーワード（ユーザー ID・氏名・略称・メールアドレスで探す）
     * @param role    立場コードで絞る（空なら絞らない）
     * @param request 今のリクエスト（条件を覚え、ページ {@code page}・行数 {@code size} を読み、ページ送りの URL を作る）
     * @param model   画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     */
    @GetMapping
    String list(CurrentUser user, @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "") String role, HttpServletRequest request, Model model) {
        user.require(Permission.USERS_MANAGE);
        ListReturn.remember(request, LIST_PATH);
        TenantContext tenant = user.tenant();
        String keyword = SearchKeyword.of(q);
        Role selectedRole = roles.find(tenant, role).orElse(null);
        Paging paging = Paging.of(request, LIST_PATH, users.count(tenant, keyword, selectedRole));
        model.addAttribute("q", keyword);
        model.addAttribute("role", selectedRole);
        model.addAttribute("roles", roles.findAll(tenant));
        paging.addTo(model);
        model.addAttribute("sizeParam", Paging.sizeParam(request));
        model.addAttribute("users", users.find(tenant, keyword, selectedRole, paging.offset(), paging.size()));
        model.addAttribute("dataUrl", csv.dataUrl(request));
        return "users/list";
    }

    /**
     * ユーザーデータ（一覧と同じ条件のすべてのユーザー）をダウンロードさせる（{@code GET /users/upload/data}）。管理者だけ。
     *
     * <p>列はテンプレートファイルと同じ（{@link UserCsv#records}。ID サービスのアカウントも入れる）。条件は一覧と同じ
     * （{@code q}・{@code role}）で、ページには分けない。ファイル名は {@code users_{yyyyMMdd-HHmmss}.csv}（日時は DB の {@code NOW()}）。
     * URL を {@code /users/upload/…} にしているのは、ユーザーの詳細の URL（{@code /users/{ユーザー ID}}）とぶつけないため。
     *
     * @param user     ログインしている人
     * @param q        キーワード（一覧と同じ）
     * @param role     立場コードで絞る（空なら絞らない）
     * @param response 応答
     * @throws IOException 書き込めなかったとき
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     */
    @GetMapping("/upload/data")
    void download(CurrentUser user, @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "") String role, HttpServletResponse response) throws IOException {
        user.require(Permission.USERS_MANAGE);
        TenantContext tenant = user.tenant();
        Role selectedRole = roles.find(tenant, role).orElse(null);
        csv.writeData(tenant, calendar.downloadTime(tenant),
                csv.records(tenant, users.find(tenant, SearchKeyword.of(q), selectedRole, 0, Integer.MAX_VALUE)), response);
    }

    /**
     * ユーザーの登録の 1 ページ目を出す（{@code GET /users/new}）。
     *
     * <p>登録は 2 ページ。1 ページ目でユーザー ID・立場・氏名・フリガナ・略称・メールアドレス（{@code t_users}）を、
     * 2 ページ目でログインに使う ID サービスのアカウント（{@code t_user_identities}。入れなくてもよい）を入力する。
     * DB に書き込むのは 2 ページ目の「登録」だけ。それまでの入力は、画面の hidden の欄で次のページへ持っていく
     * （最後にすべてをもう一度チェックする）。立場は、表示順の最後のもの（ふつうはいちばんできることが少ない立場）を選んでおく。
     *
     * @param user  ログインしている人
     * @param model 画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     */
    @GetMapping("/new")
    String newForm(CurrentUser user, Model model) {
        user.require(Permission.USERS_MANAGE);
        // 立場は、表示順の最後のもの（ふつうはいちばんできることが少ない立場）を選んでおく
        List<Role> choices = roles.findAll(user.tenant());
        Role initial = choices.isEmpty() ? null : choices.getLast();
        return showMainForm(user.tenant(), new UserRow("", initial, "", "", null, null, null, null, null), Map.of(), null,
                model);
    }

    /**
     * 1 ページ目の「次へ」（{@code POST /users/new}）。ユーザーの情報をチェックして、2 ページ目（ID サービスのアカウント）を出す。
     *
     * <p>DB には書き込まない（すでにあるユーザー ID かは SELECT で確かめ、あれば先に進ませない）。
     * メールアドレスで照合する ID サービスの欄には、メールアドレスを初期値にする。
     *
     * @param user       ログインしている人
     * @param userId     ユーザー ID（全角は半角にし、半角英数字と "."・"-"・"_" で 30 文字以内）
     * @param role       立場コード
     * @param familyName 姓（{@value #NAME_MAX} 文字まで）
     * @param givenName  名（{@value #NAME_MAX} 文字まで）
     * @param familyNameKana 姓のフリガナ（なくてもよい。{@value #KANA_MAX} 文字まで）
     * @param givenNameKana  名のフリガナ（なくてもよい。{@value #KANA_MAX} 文字まで）
     * @param shortName  略称（なくてもよい。{@value #SHORT_NAME_MAX} 文字まで）
     * @param email      メールアドレス（なくてもよい。{@value #EMAIL_MAX} 文字まで）
     * @param params     すべての入力（2 ページ目の ID サービスのアカウントの欄 {@code idp_{ID サービスのコード}} を読む）
     * @param model      画面の値を入れるモデル
     * @return 画面のテンプレートの名前（正しくなければ 1 ページ目、正しければ 2 ページ目）
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     */
    @PostMapping("/new")
    String next(CurrentUser user, @RequestParam(defaultValue = "") String userId,
            @RequestParam(defaultValue = "") String role, @RequestParam(defaultValue = "") String familyName,
            @RequestParam(defaultValue = "") String givenName, @RequestParam(required = false) String familyNameKana,
            @RequestParam(required = false) String givenNameKana, @RequestParam(required = false) String shortName,
            @RequestParam(required = false) String email,
            @RequestParam Map<String, String> params, Model model) {
        user.require(Permission.USERS_MANAGE);
        TenantContext tenant = user.tenant();
        UserRow target = userFrom(tenant, userId, role, familyName, givenName, familyNameKana, givenNameKana, shortName, email);
        List<IdpItem> idps = users.findIdps(tenant);
        Optional<String> error = validateNew(tenant, target);
        if (error.isPresent()) {
            return showMainForm(tenant, target, identityValues(idps, params), error.get(), model);
        }
        // はじめて 2 ページ目を出すときは、メールアドレスで照合する ID サービスの欄に、1 ページ目のメールアドレスを入れておく
        Map<String, String> values = new LinkedHashMap<>();
        for (IdpItem idp : idps) {
            String value = params.get(IDENTITY_PREFIX + idp.idpCode());
            if (value == null && idp.matchesByClaim() && EMAIL_CLAIM.equalsIgnoreCase(idp.matchClaim())) {
                value = target.email();
            }
            values.put(idp.idpCode(), value == null ? "" : value.strip());
        }
        return showIdentityForm(tenant, target, values, null, model);
    }

    /**
     * 2 ページ目の「← 戻る」（{@code POST /users/new/back}）。入力したもの（ID サービスのアカウントも）を残して 1 ページ目を出す。
     *
     * @param user       ログインしている人
     * @param userId     ユーザー ID（全角は半角にし、半角英数字と "."・"-"・"_" で 30 文字以内）
     * @param role       立場コード
     * @param familyName 姓（{@value #NAME_MAX} 文字まで）
     * @param givenName  名（{@value #NAME_MAX} 文字まで）
     * @param familyNameKana 姓のフリガナ（なくてもよい。{@value #KANA_MAX} 文字まで）
     * @param givenNameKana  名のフリガナ（なくてもよい。{@value #KANA_MAX} 文字まで）
     * @param shortName  略称（なくてもよい。{@value #SHORT_NAME_MAX} 文字まで）
     * @param email      メールアドレス（なくてもよい。{@value #EMAIL_MAX} 文字まで）
     * @param params     すべての入力（2 ページ目の ID サービスのアカウントの欄 {@code idp_{ID サービスのコード}} を読む）
     * @param model      画面の値を入れるモデル
     * @return 画面のテンプレートの名前（1 ページ目）
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     */
    @PostMapping("/new/back")
    String back(CurrentUser user, @RequestParam(defaultValue = "") String userId,
            @RequestParam(defaultValue = "") String role, @RequestParam(defaultValue = "") String familyName,
            @RequestParam(defaultValue = "") String givenName, @RequestParam(required = false) String familyNameKana,
            @RequestParam(required = false) String givenNameKana, @RequestParam(required = false) String shortName,
            @RequestParam(required = false) String email,
            @RequestParam Map<String, String> params, Model model) {
        user.require(Permission.USERS_MANAGE);
        TenantContext tenant = user.tenant();
        UserRow target = userFrom(tenant, userId, role, familyName, givenName, familyNameKana, givenNameKana, shortName, email);
        return showMainForm(tenant, target, identityValues(users.findIdps(tenant), params), null, model);
    }

    /**
     * 2 ページ目の「登録」（{@code POST /users}）。ユーザーと ID サービスのアカウントを、1 つのトランザクションで登録する。
     *
     * <p>アカウントの欄は {@code idp_{ID サービスのコード}}（空なら、その ID サービスは登録しない）。
     * 1 ページ目の項目が正しくなければ（そのあいだにほかの人が同じユーザー ID を登録したときも）1 ページ目に、
     * アカウントが正しくないか、ほかのユーザーが使っていれば 2 ページ目に戻す。
     *
     * @param user       ログインしている人
     * @param userId     ユーザー ID（全角は半角にし、半角英数字と "."・"-"・"_" で 30 文字以内）
     * @param role       立場コード
     * @param familyName 姓（{@value #NAME_MAX} 文字まで）
     * @param givenName  名（{@value #NAME_MAX} 文字まで）
     * @param familyNameKana 姓のフリガナ（なくてもよい。{@value #KANA_MAX} 文字まで）
     * @param givenNameKana  名のフリガナ（なくてもよい。{@value #KANA_MAX} 文字まで）
     * @param shortName  略称（なくてもよい。{@value #SHORT_NAME_MAX} 文字まで）
     * @param email      メールアドレス（なくてもよい。{@value #EMAIL_MAX} 文字まで）
     * @param params     すべての入力（2 ページ目の ID サービスのアカウントの欄 {@code idp_{ID サービスのコード}} を読む）
     * @param model      画面の値を入れるモデル（戻すとき）
     * @param redirect   登録したときのメッセージを渡す
     * @return 登録したら詳細の画面へのリダイレクト、正しくなければ 1 ページ目か 2 ページ目のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     */
    @PostMapping
    String create(CurrentUser user, @RequestParam(defaultValue = "") String userId,
            @RequestParam(defaultValue = "") String role, @RequestParam(defaultValue = "") String familyName,
            @RequestParam(defaultValue = "") String givenName, @RequestParam(required = false) String familyNameKana,
            @RequestParam(required = false) String givenNameKana, @RequestParam(required = false) String shortName,
            @RequestParam(required = false) String email,
            @RequestParam Map<String, String> params, Model model, RedirectAttributes redirect) {
        user.require(Permission.USERS_MANAGE);
        TenantContext tenant = user.tenant();
        UserRow target = userFrom(tenant, userId, role, familyName, givenName, familyNameKana, givenNameKana, shortName, email);
        List<IdpItem> idps = users.findIdps(tenant);
        Map<String, String> values = identityValues(idps, params);
        Optional<String> error = validateNew(tenant, target);
        if (error.isPresent()) {
            return showMainForm(tenant, target, values, error.get(), model);
        }
        List<NewIdentity> identities = new ArrayList<>();
        for (IdpItem idp : idps) {
            String value = FormText.clean(values.get(idp.idpCode()));
            if (value == null) {
                continue;
            }
            int max = idp.matchesByClaim() ? MATCH_VALUE_MAX : SUBJECT_MAX;
            if (!FormText.required(value, max)) {
                return showIdentityForm(tenant, target, values,
                        idp.idpName() + " の" + identityLabel(idp) + "は " + max + " 文字までです。", model);
            }
            if (FormText.hasControl(value)) {
                return showIdentityForm(tenant, target, values,
                        FormText.controlMessage(idp.idpName() + " の" + identityLabel(idp)), model);
            }
            identities.add(new NewIdentity(idp.idpCode(), idp.matchesByClaim() ? value : null,
                    idp.matchesByClaim() ? null : value));
        }
        CreateResult result = users.create(tenant, target, identities);
        return switch (result.status()) {
            case USER_EXISTS -> showMainForm(tenant, target, values, duplicateError(target.userId()), model);
            case IDENTITY_IN_USE -> {
                String idpName = idps.stream().filter(i -> i.idpCode().equalsIgnoreCase(result.idpCode()))
                        .map(IdpItem::idpName).findFirst().orElse(result.idpCode());
                yield showIdentityForm(tenant, target, values,
                        idpName + " のアカウントは、同じ値をほかのユーザーが使っています。", model);
            }
            case CREATED -> {
                redirect.addFlashAttribute("message", identities.isEmpty()
                        ? target.userId() + " を登録しました。ログインできるようにするには、ID サービスのアカウントを登録してください。"
                        : target.userId() + " を登録しました。");
                yield "redirect:/users/" + target.userId();
            }
        };
    }

    private UserRow userFrom(TenantContext tenant, String userId, String role, String familyName, String givenName,
            String familyNameKana, String givenNameKana, String shortName, String email) {
        return new UserRow(FormText.code(userId), roles.find(tenant, role).orElse(null), FormText.clean(familyName),
                FormText.clean(givenName), FormText.clean(familyNameKana), FormText.clean(givenNameKana),
                FormText.clean(shortName), FormText.clean(email), null);
    }

    // ID サービスのアカウントの欄の値（ID サービスのコード → 入力した値。欄がなければ入れない）
    private static Map<String, String> identityValues(List<IdpItem> idps, Map<String, String> params) {
        Map<String, String> values = new LinkedHashMap<>();
        for (IdpItem idp : idps) {
            String value = params.get(IDENTITY_PREFIX + idp.idpCode());
            if (value != null) {
                values.put(idp.idpCode(), value.strip());
            }
        }
        return values;
    }

    // 1 ページ目の項目のチェック。すでにあるユーザー ID（大文字・小文字だけが違うものも）は、この時点で先に進ませない（SELECT で読むだけ）
    private Optional<String> validateNew(TenantContext tenant, UserRow target) {
        if (!USER_ID.matcher(target.userId()).matches()) {
            return Optional.of("ユーザー ID は半角英数字と . _ - で 30 文字以内にしてください。");
        }
        if (CodeStart.isSymbol(target.userId())) {
            return Optional.of(CodeStart.message("ユーザー ID", target.userId()));
        }
        if (ReservedCodes.contains(target.userId())) {
            return Optional.of(ReservedCodes.message("ユーザー ID", target.userId()));
        }
        Optional<String> error = validate(target);
        if (error.isEmpty() && users.findById(tenant, target.userId()).isPresent()) {
            error = Optional.of(duplicateError(target.userId()));
        }
        return error;
    }

    private static String duplicateError(String userId) {
        return "ユーザー ID " + userId + " はすでに登録されています。";
    }

    // 照合の方法が CLAIM なら照合の値（Google はメールアドレス）、SUBJECT ならアカウント ID
    private static String identityLabel(IdpItem idp) {
        return idp.matchesByClaim() ? idp.matchClaim() : "アカウント ID";
    }

    // 1 ページ目（エラーのときと「← 戻る」では、入力したものを残して出し直す。2 ページ目のアカウントは hidden の欄で持つ）
    private String showMainForm(TenantContext tenant, UserRow target, Map<String, String> identityValues,
            String error, Model model) {
        model.addAttribute("target", target);
        model.addAttribute("roles", roles.findAll(tenant));
        model.addAttribute("identityValues", identityValues);
        model.addAttribute("error", error);
        return "users/new";
    }

    // 2 ページ目（ID サービスのアカウント）。1 ページ目の項目は表示し、hidden の欄で持つ
    private String showIdentityForm(TenantContext tenant, UserRow target, Map<String, String> identityValues,
            String error, Model model) {
        model.addAttribute("target", target);
        model.addAttribute("idps", users.findIdps(tenant));
        model.addAttribute("identityValues", identityValues);
        model.addAttribute("matchValueMax", MATCH_VALUE_MAX);
        model.addAttribute("subjectMax", SUBJECT_MAX);
        model.addAttribute("error", error);
        return "users/new-identities";
    }

    /**
     * ユーザーの CSV ファイルのアップロードの画面を出す（{@code GET /users/upload}、流れは {@link CsvUpload}）。
     *
     * <p>1. ファイルの選択 → 2. 内容の確認 →「登録」。DB に書き込むのは「登録」だけで、1 行でもエラーがあれば 1 件も登録しない。
     *
     * @param user  ログインしている人
     * @param model 画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     */
    @GetMapping("/upload")
    String uploadForm(CurrentUser user, Model model) {
        user.require(Permission.USERS_MANAGE);
        return csv.showForm(user.tenant(), List.of(), model);
    }

    /**
     * ファイルを読んでチェックし、エラーがなければ内容の確認の画面を出す（{@code POST /users/upload}）。DB には書き込まない。
     *
     * @param user  ログインしている人
     * @param file  アップロードされたファイル（なければ {@code null}）
     * @param model 画面の値を入れるモデル
     * @return 内容の確認の画面のテンプレートの名前。エラーがあれば、エラーを出したファイルの選択の画面
     * @throws IOException ファイルを読めなかったとき
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     */
    @PostMapping("/upload")
    String upload(CurrentUser user, @RequestParam(required = false) MultipartFile file, Model model)
            throws IOException {
        user.require(Permission.USERS_MANAGE);
        return csv.upload(user.tenant(), file, model);
    }

    /**
     * 内容の確認の画面の「登録」（{@code POST /users/upload/register}）。
     *
     * <p>ファイルの文字をもう一度チェックして、すべてのユーザーと ID サービスのアカウントを 1 つのトランザクションで登録する。
     * チェックのあとで DB が変わって書き込めなければ（同じユーザー ID・アカウントの登録、立場の削除による外部キーのエラーなど）、
     * 1 件も登録せず「もう一度アップロードしてください」と出す（自動ではやり直さない）。
     *
     * @param user     ログインしている人
     * @param text     ファイルの文字（確認の画面の hidden の欄 {@code csv}）
     * @param model    画面の値を入れるモデル（エラーのとき）
     * @param redirect 登録したときのメッセージを渡す
     * @return 登録したら一覧へのリダイレクト、エラーがあればファイルの選択の画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     */
    @PostMapping("/upload/register")
    String register(CurrentUser user, @RequestParam(name = "csv", defaultValue = "") String text, Model model,
            RedirectAttributes redirect) {
        user.require(Permission.USERS_MANAGE);
        return csv.register(user.tenant(), text, model, redirect);
    }

    /**
     * テンプレートファイル（見出しと見本の 3 行）をダウンロードさせる（{@code GET /users/upload/template}、{@code users-template.csv}）。
     *
     * @param user     ログインしている人
     * @param response 応答
     * @throws IOException 書き込めなかったとき
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     */
    @GetMapping("/upload/template")
    void template(CurrentUser user, HttpServletResponse response) throws IOException {
        user.require(Permission.USERS_MANAGE);
        csv.writeTemplate(user.tenant(), response);
    }

    /**
     * ユーザーの詳細の画面を出す（{@code GET /users/{ユーザー ID}}）。変更の欄、ID サービスのアカウント、講義担当の講義の数を出す。
     *
     * @param user   ログインしている人
     * @param userId ユーザー ID（大文字・小文字は区別しない）
     * @param model  画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     * @throws NotFoundException そのユーザーがいないとき
     */
    @GetMapping("/{userId}")
    String detail(CurrentUser user, @PathVariable String userId, Model model) {
        user.require(Permission.USERS_MANAGE);
        TenantContext tenant = user.tenant();
        UserRow target = users.findById(tenant, userId).orElseThrow(NotFoundException::new);
        model.addAttribute("target", target);
        model.addAttribute("roles", roles.findAll(tenant));
        model.addAttribute("self", user.userId().equalsIgnoreCase(target.userId()));
        model.addAttribute("loginIdp", user.idpCode());
        List<IdentityRow> identities = users.findIdentities(tenant, userId);
        model.addAttribute("identities", identities);
        // デモ用のログインが結び付いたユーザー：役割の変更と削除をさせない（デモを試すほかの人がログインできなくなるため）
        model.addAttribute("demoUser", identities.stream().anyMatch(IdentityRow::demo));
        model.addAttribute("idps", users.findIdps(tenant));
        model.addAttribute("lectureCount", users.countLectures(tenant, userId));
        return "users/detail";
    }

    /**
     * ユーザーの立場・氏名・フリガナ・略称・メールアドレスを変える（{@code POST /users/{ユーザー ID}}）。
     *
     * <p>自分自身の立場は変えられない。講義担当になっている人を「講義担当にできない」立場に変えることは止めない（操作者の責任とすると決めた）。
     *
     * @param user       ログインしている人
     * @param userId     ユーザー ID（URL。変えられない）
     * @param role       立場コード
     * @param familyName 姓
     * @param givenName  名
     * @param familyNameKana 姓のフリガナ（なくてもよい）
     * @param givenNameKana  名のフリガナ（なくてもよい）
     * @param shortName  略称（なくてもよい）
     * @param email      メールアドレス（なくてもよい。ID サービスの照合の値は変わらない）
     * @param redirect   結果のメッセージを渡す
     * @return 詳細の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     * @throws NotFoundException そのユーザーがいないとき
     */
    @PostMapping("/{userId}")
    String update(CurrentUser user, @PathVariable String userId, @RequestParam String role,
            @RequestParam String familyName, @RequestParam String givenName,
            @RequestParam(required = false) String familyNameKana, @RequestParam(required = false) String givenNameKana,
            @RequestParam(required = false) String shortName, @RequestParam(required = false) String email,
            RedirectAttributes redirect) {
        user.require(Permission.USERS_MANAGE);
        UserRow current = users.findById(user.tenant(), userId).orElseThrow(NotFoundException::new);
        UserRow target = userFrom(user.tenant(), userId, role, familyName, givenName, familyNameKana, givenNameKana,
                shortName, email);
        Optional<String> error = validate(target);
        // ユーザー ID は大文字・小文字を区別しない（DB と同じ）。URL の ID は大文字・小文字が違うこともある
        if (error.isEmpty() && user.userId().equalsIgnoreCase(current.userId()) && !target.role().is(current.role())) {
            error = Optional.of("自分自身の役割は変えられません。");
        }
        if (error.isEmpty() && !target.role().is(current.role()) && isDemoUser(user.tenant(), current.userId())) {
            error = Optional.of("デモ用のユーザーの役割は変えられません。");
        }
        if (error.isEmpty()) {
            users.update(user.tenant(), target);
        }
        redirect.addFlashAttribute("message", error.orElse("変更しました。"));
        return "redirect:/users/{userId}";
    }

    /**
     * ユーザーを削除する（{@code POST /users/{ユーザー ID}/delete}、ID サービスのアカウントもいっしょに）。
     *
     * <p>自分自身と、講義担当になっているユーザーは削除しない。
     * URL のユーザー ID は、DB が同じとみなす別の書き方（大文字・小文字、全角、末尾の空白、アクセント付きの文字）のこともあるので、
     * 自分自身かどうかは、DB から読んだユーザー ID で比べる（URL の文字で比べると、別の書き方で自分自身を削除できてしまう）。
     *
     * @param user     ログインしている人
     * @param userId   ユーザー ID（URL。DB が同じとみなす別の書き方でもよい）
     * @param request  今のリクエスト（削除したあと、同じ条件の一覧へ戻す）
     * @param redirect 結果のメッセージを渡す
     * @return 削除したら一覧へのリダイレクト、削除しなければ詳細の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     * @throws NotFoundException そのユーザーがいないとき
     */
    @PostMapping("/{userId}/delete")
    String remove(CurrentUser user, @PathVariable String userId, HttpServletRequest request,
            RedirectAttributes redirect) {
        user.require(Permission.USERS_MANAGE);
        // URL の ID は、DB が同じとみなす別の書き方（大文字・小文字、全角、末尾の空白など）のこともあるので、
        // 自分自身かどうかは、DB から読んだ ID で比べる
        String targetId = users.findById(user.tenant(), userId).orElseThrow(NotFoundException::new).userId();
        if (user.userId().equalsIgnoreCase(targetId)) {
            redirect.addFlashAttribute("message", "自分自身は削除できません。");
            return "redirect:/users/{userId}";
        }
        if (isDemoUser(user.tenant(), targetId)) {
            redirect.addFlashAttribute("message", "デモ用のユーザーは削除できません。");
            return "redirect:/users/{userId}";
        }
        return switch (users.remove(user.tenant(), targetId)) {
            case REMOVED -> {
                redirect.addFlashAttribute("message", targetId + " を削除しました。");
                // 削除したあとは、最後に表示した一覧と同じ条件の一覧へ
                yield "redirect:" + ListReturn.url(request, LIST_PATH);
            }
            case NOT_FOUND -> throw new NotFoundException();
            case INSTRUCTOR -> {
                redirect.addFlashAttribute("message",
                        targetId + " は講義担当になっている講義があるため、削除できません。先に講義担当から削除してください。");
                yield "redirect:/users/{userId}";
            }
        };
    }

    /**
     * ID サービスのアカウントを登録する（{@code POST /users/{ユーザー ID}/identities}）。
     *
     * @param user     ログインしている人
     * @param userId   ユーザー ID
     * @param idpCode  ID サービスのコード
     * @param value    照合の方法が CLAIM なら照合の値、SUBJECT ならアカウント ID
     * @param redirect 結果のメッセージを渡す
     * @return 詳細の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     * @throws NotFoundException そのユーザーか ID サービスがないとき
     */
    @PostMapping("/{userId}/identities")
    String addIdentity(CurrentUser user, @PathVariable String userId, @RequestParam String idpCode,
            @RequestParam(required = false) String value, RedirectAttributes redirect) {
        user.require(Permission.USERS_MANAGE);
        TenantContext tenant = user.tenant();
        users.findById(tenant, userId).orElseThrow(NotFoundException::new);
        IdpItem idp = users.findIdps(tenant).stream()
                .filter(i -> i.idpCode().equalsIgnoreCase(idpCode))
                .findFirst()
                .orElseThrow(NotFoundException::new);
        String cleaned = FormText.clean(value);
        int max = idp.matchesByClaim() ? MATCH_VALUE_MAX : SUBJECT_MAX;
        String message;
        if (!FormText.required(cleaned, max)) {
            message = (idp.matchesByClaim() ? idp.matchClaim() : "アカウント ID") + " を入力してください（" + max + " 文字まで）。";
        } else if (FormText.hasControl(cleaned)) {
            message = FormText.controlMessage(idp.matchesByClaim() ? idp.matchClaim() : "アカウント ID");
        } else if (users.addIdentity(tenant, userId, idp.idpCode(),
                idp.matchesByClaim() ? cleaned : null, idp.matchesByClaim() ? null : cleaned)) {
            message = idp.idpName() + " のアカウントを登録しました。";
        } else {
            message = idp.idpName() + " のアカウントは、このユーザーに登録済みか、同じ値を別のユーザーが使っています。";
        }
        redirect.addFlashAttribute("message", message);
        return "redirect:/users/{userId}";
    }

    /**
     * 一覧のチェックボックスで選んだ ID サービスのアカウントの登録を、まとめて削除する
     * （{@code POST /users/{ユーザー ID}/identities/selected/delete}）。
     *
     * <p>自分が今ログインに使っている ID サービスの登録は削除しない。削除したアカウントではログインできなくなる。
     * 自分自身か、今ログインに使っている ID サービスかは、DB から読んだユーザー ID と、登録されている ID サービスのコード
     * （{@link UserRepository#findIdentityCode}）で比べる（URL・欄の値は、DB が同じとみなす別の書き方のこともある）。
     *
     * @param user     ログインしている人
     * @param userId   ユーザー ID（URL。DB が同じとみなす別の書き方でもよい）
     * @param selected 選んだ ID サービスのコード（何も選ばなければ {@code null}）
     * @param redirect 結果のメッセージを渡す
     * @return 詳細の画面へのリダイレクト
     * @throws net.mayuzumi.ams.web.ForbiddenException ユーザーを管理できない立場のとき
     * @throws NotFoundException そのユーザーがいないとき
     */
    @PostMapping("/{userId}/identities/selected/delete")
    String removeIdentities(CurrentUser user, @PathVariable String userId,
            @RequestParam(name = "idpCodes", required = false) List<String> selected, RedirectAttributes redirect) {
        user.require(Permission.USERS_MANAGE);
        // 自分自身か、今ログインに使っている ID サービスかは、DB から読んだ ID・コードで比べる（URL・欄の値は書き方が違うこともある）
        String targetId = users.findById(user.tenant(), userId).orElseThrow(NotFoundException::new).userId();
        List<String> codes = BulkDelete.selected(selected);
        if (codes.isEmpty()) {
            redirect.addFlashAttribute("message", "削除する ID サービスのアカウントを選んでください。");
            return "redirect:/users/{userId}";
        }
        BulkDelete result = new BulkDelete();
        // デモ用のユーザーは、ログインの登録をどれも消させない（デモのボタンと、実演用に VM で結び付けた Google など。
        // infra/db-vm/07_demo_google.sh。消されると、デモを試すほかの人や実演がログインできなくなる）
        boolean demoUser = isDemoUser(user.tenant(), targetId);
        for (String code : codes) {
            String idpCode = users.findIdentityCode(user.tenant(), targetId, code).orElse(null);
            if (idpCode == null) {
                result.skip(code, "登録がありません。");
            } else if (demoUser) {
                result.skip(code, "デモ用のユーザーのログインの登録は削除できません。");
            } else if (user.userId().equalsIgnoreCase(targetId) && user.idpCode().equalsIgnoreCase(idpCode)) {
                result.skip(code, "今ログインに使っている ID サービスのため、削除できませんでした。");
            } else if (users.removeIdentity(user.tenant(), targetId, idpCode)) {
                result.removed();
            } else {
                result.skip(code, "登録がありません。");
            }
        }
        redirect.addFlashAttribute("message", result.message(result.removedCount()
                + " 件の ID サービスのアカウントの登録を削除しました。そのアカウントではログインできなくなります。"));
        return "redirect:/users/{userId}";
    }

    // デモ用のログイン（方式が DEMO の ID サービス）が結び付いたユーザーか（役割の変更・削除をさせない）
    private boolean isDemoUser(TenantContext tenant, String userId) {
        return users.findIdentities(tenant, userId).stream().anyMatch(IdentityRow::demo);
    }

    /**
     * ユーザーの項目（ユーザー ID 以外）を確かめる（画面の登録・変更と CSV ファイルで同じ）。
     *
     * @param target 確かめるユーザー（立場が見つからなければ {@code null} を入れる）
     * @return 問題がなければ空、あれば画面に出す理由（立場・姓と名・フリガナ・略称・メールアドレスの形）
     */
    static Optional<String> validate(UserRow target) {
        if (target.role() == null) {
            return Optional.of("役割を選んでください。");
        }
        if (!FormText.required(target.familyName(), NAME_MAX) || !FormText.required(target.givenName(), NAME_MAX)) {
            return Optional.of("姓と名を入力してください（それぞれ " + NAME_MAX + " 文字まで）。");
        }
        if (FormText.hasControl(target.familyName()) || FormText.hasControl(target.givenName())) {
            return Optional.of(FormText.controlMessage("氏名"));
        }
        // フリガナの文字は制限しない（ひらがな・カタカナのほか、外国の方のアルファベットなども使える）
        if (!FormText.optional(target.familyNameKana(), KANA_MAX)
                || !FormText.optional(target.givenNameKana(), KANA_MAX)) {
            return Optional.of("フリガナは、それぞれ " + KANA_MAX + " 文字までです。");
        }
        if (FormText.hasControl(target.familyNameKana()) || FormText.hasControl(target.givenNameKana())) {
            return Optional.of(FormText.controlMessage("フリガナ"));
        }
        if (!FormText.optional(target.shortName(), SHORT_NAME_MAX)) {
            return Optional.of("略称は " + SHORT_NAME_MAX + " 文字までです。");
        }
        if (FormText.hasControl(target.shortName())) {
            return Optional.of(FormText.controlMessage("略称"));
        }
        if (!FormText.optional(target.email(), EMAIL_MAX)
                || (target.email() != null && !target.email().contains("@"))
                || FormText.hasControl(target.email())) {
            return Optional.of("メールアドレスの形が正しくありません。");
        }
        return Optional.empty();
    }
}
