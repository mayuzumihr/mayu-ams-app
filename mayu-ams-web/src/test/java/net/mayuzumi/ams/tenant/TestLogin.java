package net.mayuzumi.ams.tenant;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 結合テスト用：そのユーザーとしてログインしていることにする。
 * ID サービスは開発用の LOCAL にするので、t_user_identities の登録がなくても通る。
 * 名前と立場は、本番と同じく CurrentUserFilter がリクエストのたびに t_users から読み直す。
 */
public final class TestLogin {

    private TestLogin() {
    }

    /** リポジトリを直接呼ぶテスト用のテナント（アプリでは、テナントはログインからだけ決まる） */
    public static TenantContext tenant(String tenantCode) {
        return new TenantContext(tenantCode);
    }

    public static RequestPostProcessor as(String tenantCode, String userId) {
        return as(tenantCode, userId, CurrentUser.LOCAL_IDP);
    }

    /** ログインに使った ID サービスを決めてログインしていることにする（画面に出す ID サービスの名前を確かめるとき） */
    public static RequestPostProcessor as(String tenantCode, String userId, String idpCode) {
        return as(tenantCode, userId, idpCode, null);
    }

    /**
     * ログインに使った ID サービスのアカウント ID（idpSubject）も決めてログインしていることにする
     * （今の登録のアカウント ID と違えば、ログインが切れることを確かめるとき）。null なら、アカウント ID は比べない
     */
    public static RequestPostProcessor as(String tenantCode, String userId, String idpCode, String idpSubject) {
        CurrentUser user = new CurrentUser(new TenantContext(tenantCode), userId, userId, null,
                idpCode, new Role("TEACHER", "一般教員", 5, false, true, 0, 0, 0, 0));
        OidcIdToken token = new OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(600),
                Map.of("sub", userId));
        LoginUser principal = new LoginUser(user, new DefaultOidcUser(List.of(), token), idpSubject);
        return authentication(new OAuth2AuthenticationToken(principal, List.of(), tenantCode + ".TEST"));
    }
}
