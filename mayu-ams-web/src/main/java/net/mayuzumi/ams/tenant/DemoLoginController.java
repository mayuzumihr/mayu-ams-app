package net.mayuzumi.ams.tenant;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.event.InteractiveAuthenticationSuccessEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import net.mayuzumi.ams.web.NotFoundException;

/**
 * デモ用のログイン（方式が DEMO の ID サービス）。ポートフォリオとして公開するデモ用のテナントで、だれでも試せるようにする。
 *
 * <p>ログイン画面のボタン（POST。CSRF のトークンが要る）を押すと、ID サービスを使わず、そのボタンに結び付いたユーザーとしてログインする。
 * ボタンは {@code t_tenant_idps} の 1 行（方式が DEMO の種類のもの）で、ユーザーは {@code t_user_identities} の
 * アカウント ID を {@link #DEMO_SUBJECT} にして結び付ける。ユーザーを決めるのも、リクエストのたびに読み直すのも、
 * ほかの ID サービスと同じ {@link LoginService} を通す（結び付きを消せば、ログインはすぐに切れる）。
 *
 * <p>DEMO の行を入れたテナントだけで使える。本物のユーザーがいるテナントには入れないこと（だれでもそのユーザーとしてログインできる）。
 */
@Controller
class DemoLoginController {

    /** デモ用のユーザーを結び付ける、アカウント ID（{@code t_user_identities.idp_subject}）。 */
    static final String DEMO_SUBJECT = "demo";

    private static final Logger log = LoggerFactory.getLogger(DemoLoginController.class);

    private final TenantDirectory tenants;
    private final IdpDirectory idps;
    private final LoginService login;
    private final ApplicationEventPublisher events;
    private final SecurityContextRepository contexts = new HttpSessionSecurityContextRepository();
    private final ChangeSessionIdAuthenticationStrategy sessionFixation = new ChangeSessionIdAuthenticationStrategy();

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param tenants テナントを探す部品
     * @param idps    ID サービスを読む部品
     * @param login   ログインしている人を決める部品
     * @param events  ログインが済んだことを知らせる（ID サービスでのログインと同じ {@link InteractiveAuthenticationSuccessEvent}。アクセスログが受ける）
     */
    DemoLoginController(TenantDirectory tenants, IdpDirectory idps, LoginService login, ApplicationEventPublisher events) {
        this.tenants = tenants;
        this.idps = idps;
        this.login = login;
        this.events = events;
    }

    /**
     * デモ用のボタンでログインする（{@code POST /login/{テナントコード}/demo/{ID サービスコード}}）。
     *
     * <p>セッションの ID は変える（ログインの前の ID を使い続けさせない）。ログインからの上限の時間は、ここから数え直す。
     *
     * @param tenantCode テナントコード（URL）
     * @param idpCode    ID サービスのコード（URL。方式が DEMO のもの）
     * @param request    今のリクエスト
     * @param response   応答
     * @return ログインできればトップ画面、ユーザーが結び付いていなければログイン画面（{@code ?failed=1}）へのリダイレクト
     * @throws NotFoundException テナントか ID サービスがないとき、方式が DEMO でないとき、登録されている形と 1 文字でも違うとき
     */
    @PostMapping("/login/{tenantCode}/demo/{idpCode}")
    String demoLogin(@PathVariable String tenantCode, @PathVariable String idpCode,
            HttpServletRequest request, HttpServletResponse response) {
        // DB の照合順序は大文字・小文字などの違いを同じとみなすので、登録されている形と同じものだけを受け付ける
        TenantContext tenant = tenants.findByCode(tenantCode)
                .filter(t -> t.tenantCode().equals(tenantCode))
                .orElseThrow(NotFoundException::new);
        IdpConfig idp = idps.find(tenant, idpCode)
                .filter(IdpConfig::isDemo)
                .filter(i -> i.idpCode().equals(idpCode))
                .orElseThrow(NotFoundException::new);

        Optional<CurrentUser> user = login.login(tenant, idp, Map.of(idp.subjectClaim(), DEMO_SUBJECT));
        if (user.isEmpty()) {
            return "redirect:/login/" + tenant.tenantCode() + "?" + LoginFailureHandler.FAILED_PARAM + "=1";
        }

        Authentication authentication = authentication(tenant, idp, user.get());
        sessionFixation.onAuthentication(authentication, request, response);
        HttpSession session = request.getSession(true);
        session.removeAttribute(LoginTimeLimitFilter.LOGIN_AT);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        log.info("デモ用のログイン: tenant={} idp={}", tenant.tenantCode(), idp.idpCode());
        events.publishEvent(new InteractiveAuthenticationSuccessEvent(authentication, getClass()));
        return "redirect:/";
    }

    /**
     * ほかの ID サービスでログインしたときと同じ形の、認証の情報を作る。
     *
     * <p>ID トークンは ID サービスから届いたものではなく、ここで作る（アプリの中でだけ使う。外へは出さない）。
     *
     * @param tenant テナント
     * @param idp    ID サービス（方式が DEMO のもの）
     * @param user   ログインしている人
     * @return 認証の情報（{@link LoginUser} を持つ）
     */
    static Authentication authentication(TenantContext tenant, IdpConfig idp, CurrentUser user) {
        Instant now = Instant.now();
        OidcIdToken token = new OidcIdToken(DEMO_SUBJECT, now, now.plusSeconds(60),
                Map.of("sub", DEMO_SUBJECT));
        LoginUser principal = new LoginUser(user, new DefaultOidcUser(List.of(), token), DEMO_SUBJECT);
        return new OAuth2AuthenticationToken(principal, List.of(),
                DbClientRegistrationRepository.registrationId(tenant, idp.idpCode()));
    }
}
