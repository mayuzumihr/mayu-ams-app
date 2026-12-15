package net.mayuzumi.ams.tenant;

import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Component;

/**
 * ID サービス（OIDC）でのログインが済んだあとに、{@code t_user_identities} で本人を確認する。
 *
 * <p>確認できなければ、ログインを失敗させる（セッションは作らない）。開発用の起動（local）では使わない。
 */
@Component
@Profile("!local")
class LoginOidcUserService implements OAuth2UserService<OidcUserRequest, OidcUser> {

    /** ログインを断ったときのエラーコード。「利用できません」画面で、ログインしたアカウントを表示するために使う。 */
    static final String DENIED = "access_denied";

    private final OidcUserService delegate = new OidcUserService();
    private final DbClientRegistrationRepository registrations;
    private final LoginService login;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param registrations ログインに使った接続から、テナントと ID サービスを決める部品
     * @param login         ログインしている人を決める部品
     */
    LoginOidcUserService(DbClientRegistrationRepository registrations, LoginService login) {
        this.registrations = registrations;
        this.login = login;
    }

    /**
     * ID サービスから届いたユーザーで、ログインしている人を決める。
     *
     * @param request ID サービスへの問い合わせ（ログインに使った接続の名前を含む）
     * @return 本人を確認できた人（{@link LoginUser}。ログインに使ったアカウント ID を持つ）
     * @throws OAuth2AuthenticationException 本人を確認できないとき（エラーコードは {@link #DENIED}、
     *                                       説明はログインしたアカウントのメールアドレスか、なければアカウント ID）
     */
    @Override
    public OidcUser loadUser(OidcUserRequest request) throws OAuth2AuthenticationException {
        OidcUser oidcUser = delegate.loadUser(request);
        String registrationId = request.getClientRegistration().getRegistrationId();
        return registrations.resolve(registrationId)
                .flatMap(t -> login.login(t.tenant(), t.idp(), oidcUser.getClaims())
                        // ログインに使ったアカウント ID をセッションに持ち、リクエストのたびに今の登録と比べる（LoginService.reload）
                        .map(user -> (OidcUser) new LoginUser(user, oidcUser,
                                LoginService.subject(t.idp(), oidcUser.getClaims()))))
                .orElseThrow(() -> denied(oidcUser));
    }

    private static OAuth2AuthenticationException denied(OidcUser oidcUser) {
        String account = oidcUser.getEmail() != null ? oidcUser.getEmail() : oidcUser.getSubject();
        return new OAuth2AuthenticationException(new OAuth2Error(DENIED, account, null));
    }
}
