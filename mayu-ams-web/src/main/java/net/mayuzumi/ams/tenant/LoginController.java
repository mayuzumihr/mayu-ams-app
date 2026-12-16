package net.mayuzumi.ams.tenant;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.WebAttributes;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import net.mayuzumi.ams.web.CookieSettings;
import net.mayuzumi.ams.web.NotFoundException;

/**
 * ログイン画面と「利用できません」画面。
 *
 * <p>ログイン画面はテナントごと（{@code /login/{テナントコード}}）で、そのテナントの ID サービスのボタンを並べる。
 * 見出しにはテナントのロゴを出し、ロゴのファイルがなければテナント名を出す。
 * {@code /login} は、最後に開いたテナントのログイン画面（cookie で覚える）に戻す。
 * テナントはここでの URL とボタンからだけ決まり、ログインしたあとの画面の入力からは決めない（コントローラーの URL に tenant を使えるのはここだけ）。
 */
@Controller
class LoginController {

    /** 「利用できません」画面のパス（ログインを断ったときの行き先）。 */
    static final String DENIED_PATH = "/login/denied";

    // ログインしたアカウント（開発用の local から渡す。リクエストの属性。サーバーの中だけの値）
    private static final String DENIED_ACCOUNT = LoginController.class.getName() + ".account";

    // 最後に開いたテナントのログイン画面（/login から戻すため）
    private static final String TENANT_COOKIE = "ams_tenant";

    /**
     * ログイン画面のボタン 1 つ。
     *
     * @param name    ボタンの表示名（{@code t_tenant_idps.idp_name}）
     * @param idpType ID サービスの種類（ボタンの見た目に使う）
     * @param url     押したときに開く URL（Spring Security のログインの開始の URL）
     * @param iconUrl ボタンのアイコンの URL（なければ {@code null}）
     */
    record LoginButton(String name, String idpType, String url, String iconUrl) {

        /**
         * 表示名の本体（「システム管理者として試す（レベル 1：すべての操作）」の「システム管理者として試す」）。
         * 末尾に全角のかっこの補足がなければ、表示名をそのまま返す。
         *
         * @return 表示名の本体
         */
        public String title() {
            int open = detailStart();
            return open < 0 ? name : name.substring(0, open);
        }

        /**
         * 表示名の末尾の全角のかっこの中（「レベル 1：すべての操作」）。デモのボタンでは 2 行目に小さく出す。
         *
         * @return かっこの中（なければ {@code null}）
         */
        public String detail() {
            int open = detailStart();
            return open < 0 ? null : name.substring(open + 1, name.length() - 1);
        }

        /** 末尾の補足の「（」の位置（表示名が「…（…）」の形でなければ -1）。 */
        private int detailStart() {
            int open = name.indexOf('（');
            return open > 0 && name.endsWith("）") && open < name.length() - 2 ? open : -1;
        }
    }

    /** ボタンのアイコンの置き場所（ログインの前でも見られる /img/ の下）。 */
    private static final String ICON_DIR = "/img/idp/";

    /** アイコンのファイル名の形（パスの区切りや ".." を入れさせない）。 */
    private static final Pattern ICON_NAME = Pattern.compile("[a-z0-9-]+\\.svg");

    /** テナントのロゴの置き場所（/img/ の下、テナントごとのサブディレクトリーに置く）。 */
    private static final String LOGO_DIR = "/img/tenant/";

    /** ロゴのサブディレクトリー名とファイル名の形（パスの区切りや ".." を入れさせない）。 */
    private static final Pattern LOGO_DIR_NAME = Pattern.compile("[a-z0-9-]+");
    private static final Pattern LOGO_FILE_NAME = Pattern.compile("[a-z0-9-]+\\.(png|svg)");

    private final TenantDirectory tenants;
    private final IdpDirectory idps;
    // テナントの cookie の期限（ams.cookie.tenant.max-age）
    private final Duration tenantCookieMaxAge;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param tenants テナントを探す部品
     * @param idps    ID サービスを読む部品
     * @param cookies cookie の設定（{@code ams.cookie}。テナントの cookie の期限）
     */
    LoginController(TenantDirectory tenants, IdpDirectory idps, CookieSettings cookies) {
        this.tenants = tenants;
        this.idps = idps;
        this.tenantCookieMaxAge = cookies.tenant().maxAge();
    }

    /**
     * 開発用（local）のログインから、「利用できません」画面に切り替える。
     *
     * @param request  今のリクエスト
     * @param response 応答
     * @param account  画面に出すアカウント（「テナントコード / ユーザー ID」）
     * @throws ServletException 画面の処理に切り替えられなかったとき
     * @throws IOException      応答を書けなかったとき
     */
    static void forwardDenied(HttpServletRequest request, HttpServletResponse response, String account)
            throws ServletException, IOException {
        request.setAttribute(DENIED_ACCOUNT, account);
        request.getRequestDispatcher(DENIED_PATH).forward(request, response);
    }

    /**
     * テナントを選ぶ前のログイン画面（{@code GET /login}）。
     *
     * <p>ログインが切れたあとの画面から送ったフォームを戻したとき（{@code ?expired=1}。{@link StaleFormAccessDeniedHandler}）と、
     * ID サービスでのログインを完了できなかったとき（{@code ?failed=1}。{@link LoginFailureHandler}）は、行き先の画面にも同じ印を付け、理由を出す。
     *
     * @param tenantCode 最後に開いたテナントのログイン画面のテナントコード（cookie。なければ {@code null}）
     * @param expired    ログインが切れたため戻したときの印（なければ {@code null}）
     * @param failed     ログインを完了できなかったときの印（なければ {@code null}）
     * @param model      画面の値を入れるモデル
     * @return cookie のテナントがあればそのログイン画面へのリダイレクト、なければテナントを選ぶ案内の画面
     */
    @GetMapping("/login")
    String login(@CookieValue(name = TENANT_COOKIE, required = false) String tenantCode,
            @RequestParam(name = StaleFormAccessDeniedHandler.EXPIRED_PARAM, required = false) String expired,
            @RequestParam(name = LoginFailureHandler.FAILED_PARAM, required = false) String failed,
            Model model) {
        // リダイレクト先には cookie の文字ではなく、DB に登録されているテナントコードを使う（cookie は書き換えられるため）
        Optional<TenantContext> tenant = tenantCode == null ? Optional.empty() : tenants.findByCode(tenantCode);
        if (tenant.isPresent()) {
            String notices = (expired != null ? "&" + StaleFormAccessDeniedHandler.EXPIRED_PARAM + "=1" : "")
                    + (failed != null ? "&" + LoginFailureHandler.FAILED_PARAM + "=1" : "");
            return "redirect:/login/" + tenant.get().tenantCode() + (notices.isEmpty() ? "" : "?" + notices.substring(1));
        }
        model.addAttribute("expired", expired != null);
        model.addAttribute("failed", failed != null);
        return "login/select";
    }

    /**
     * テナントのログイン画面（{@code GET /login/{テナントコード}}）。
     *
     * <p>テナントの OIDC の ID サービスのボタンと、デモ用のボタン（方式が DEMO のもの）を並べ、次に {@code /login} を開いたときのためにテナントコードを cookie に入れる（期限は {@code ams.cookie.tenant.max-age}。今は 1 年）。
     *
     * @param tenantCode テナントコード（URL）
     * @param expired    ログインが切れたため戻したときの印（{@code ?expired=1}。あれば「ログインが切れたため…」を出す。なければ {@code null}）
     * @param failed     ログインを完了できなかったときの印（{@code ?failed=1}。あれば「ログインを完了できませんでした…」を出す。なければ {@code null}）
     * @param request    今のリクエスト（cookie の secure を決める）
     * @param response   応答（cookie を入れる）
     * @param model      画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     * @throws NotFoundException テナントがないとき
     */
    @GetMapping("/login/{tenantCode}")
    String tenantLogin(@PathVariable String tenantCode,
            @RequestParam(name = StaleFormAccessDeniedHandler.EXPIRED_PARAM, required = false) String expired,
            @RequestParam(name = LoginFailureHandler.FAILED_PARAM, required = false) String failed,
            HttpServletRequest request, HttpServletResponse response, Model model) {
        TenantContext tenant = tenants.findByCode(tenantCode).orElseThrow(NotFoundException::new);
        List<IdpConfig> all = idps.findAll(tenant);
        List<LoginButton> buttons = all.stream()
                .filter(IdpConfig::isOidc)
                .map(idp -> new LoginButton(idp.idpName(), idp.idpType(),
                        "/oauth2/authorization/" + DbClientRegistrationRepository.registrationId(tenant, idp.idpCode()),
                        iconUrl(idp.iconName())))
                .toList();
        // デモ用のボタン（DemoLoginController。押すと POST するので、リンクではなくフォームにする）
        List<LoginButton> demoButtons = all.stream()
                .filter(IdpConfig::isDemo)
                .map(idp -> new LoginButton(idp.idpName(), idp.idpType(),
                        "/login/" + tenant.tenantCode() + "/demo/" + idp.idpCode(), null))
                .toList();
        ResponseCookie cookie = ResponseCookie.from(TENANT_COOKIE, tenant.tenantCode())
                .path("/")
                .maxAge(tenantCookieMaxAge)
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Lax")
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        model.addAttribute("tenantName", tenants.findName(tenant));
        // テナント名の代わりに出すロゴ（なければテナント名を出す）
        model.addAttribute("tenantLogoUrl", tenants.findLogo(tenant)
                .map(logo -> logoUrl(logo.logoDirName(), logo.logoFileName()))
                .orElse(null));
        model.addAttribute("buttons", buttons);
        model.addAttribute("demoButtons", demoButtons);
        model.addAttribute("expired", expired != null);
        model.addAttribute("failed", failed != null);
        return "login/tenant";
    }

    /**
     * 「利用できません」画面（{@link #DENIED_PATH}、HTTP の 403）。
     *
     * <p>POST の途中で断られることもあるので、メソッドを問わず受ける。本人を確認できなかったとき（{@link LoginOidcUserService#DENIED}）と、
     * 開発用のログインでユーザーがいないときだけ、ログインしたアカウントを出す（ほかの失敗の詳細は出さない）。
     *
     * @param request  今のリクエスト（セッションのログインの失敗と、開発用のアカウントを読む）
     * @param response 応答（状態を 403 にする）
     * @param model    画面の値を入れるモデル
     * @return 画面のテンプレートの名前
     */
    @RequestMapping(DENIED_PATH)
    String denied(HttpServletRequest request, HttpServletResponse response, Model model) {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        Object account = request.getAttribute(DENIED_ACCOUNT);
        HttpSession session = request.getSession(false);
        if (session != null
                && session.getAttribute(WebAttributes.AUTHENTICATION_EXCEPTION) instanceof OAuth2AuthenticationException e) {
            // 本人を確認できなかったときだけ、アカウントを表示する（他の失敗の詳細は出さない）
            if (LoginOidcUserService.DENIED.equals(e.getError().getErrorCode())) {
                account = e.getError().getDescription();
            }
            session.removeAttribute(WebAttributes.AUTHENTICATION_EXCEPTION);
        }
        model.addAttribute("account", account);
        return "login/denied";
    }

    /**
     * ボタンのアイコンの URL を作る。
     *
     * <p>コードにファイル名は書かず、{@code t_tenant_idp_types.icon_name} から作る。まだ画像のない ID サービスは出さない。
     *
     * @param iconName アイコンのファイル名（英小文字・数字・"-" で、{@code .svg} で終わるものだけ）
     * @return アイコンの URL。名前の形が正しくないとき、ファイルがアプリの中にないときは {@code null}
     */
    static String iconUrl(String iconName) {
        if (iconName == null || !ICON_NAME.matcher(iconName).matches()
                || !new ClassPathResource("static" + ICON_DIR + iconName).exists()) {
            return null;
        }
        return ICON_DIR + iconName;
    }

    /**
     * テナントのロゴの URL を作る。
     *
     * @param dirName  サブディレクトリー名（英小文字・数字・"-"）
     * @param fileName ファイル名（英小文字・数字・"-" で、{@code .png} か {@code .svg} で終わるもの）
     * @return ロゴの URL。名前の形が正しくないとき、ファイルがアプリの中にないときは {@code null}（テナント名を出す）
     */
    static String logoUrl(String dirName, String fileName) {
        if (dirName == null || fileName == null
                || !LOGO_DIR_NAME.matcher(dirName).matches() || !LOGO_FILE_NAME.matcher(fileName).matches()) {
            return null;
        }
        String path = LOGO_DIR + dirName + "/" + fileName;
        return new ClassPathResource("static" + path).exists() ? path : null;
    }
}
