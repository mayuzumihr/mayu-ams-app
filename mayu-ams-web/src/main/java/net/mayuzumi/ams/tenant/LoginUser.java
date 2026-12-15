package net.mayuzumi.ams.tenant;

import java.io.Serial;

import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

/**
 * ID サービスでログインし、{@code t_user_identities} で本人を確認できた人。
 *
 * <p>Spring Security の認証の情報としてセッションに保存する。{@link #getName()} は「テナントコード/ユーザー ID」で、
 * {@code SPRING_SESSION.PRINCIPAL_NAME} に入るので、ログインを止めた人のセッションを探すときに使える。
 */
class LoginUser extends DefaultOidcUser {

    @Serial
    private static final long serialVersionUID = 1L;

    private final CurrentUser currentUser;

    // ログインに使った ID サービスのアカウント ID（t_user_identities.idp_subject と比べる値）。
    // この項目を足す前に保存されたセッションでは null（そのセッションは、アカウント ID を比べずに確認する）
    private final String idpSubject;

    /**
     * アカウント ID を持たずに作る（テストなど、アカウント ID を比べないとき）。
     *
     * @param currentUser ログインしている人
     * @param oidcUser    ID サービスから受け取った人の情報
     */
    LoginUser(CurrentUser currentUser, OidcUser oidcUser) {
        this(currentUser, oidcUser, null);
    }

    /**
     * オブジェクトの生成（{@link LoginOidcUserService} が呼び出す）。
     *
     * @param currentUser ログインしている人
     * @param oidcUser    ID サービスから受け取った人の情報（権限・ID トークン・ユーザー情報を引き継ぐ）
     * @param idpSubject  ログインに使った ID サービスのアカウント ID（分からなければ {@code null}）
     */
    LoginUser(CurrentUser currentUser, OidcUser oidcUser, String idpSubject) {
        super(oidcUser.getAuthorities(), oidcUser.getIdToken(), oidcUser.getUserInfo(), IdTokenClaimNames.SUB);
        this.currentUser = currentUser;
        this.idpSubject = idpSubject;
    }

    /**
     * ログインしたときの、ログインしている人を返す（名前と立場は、リクエストのたびに {@link LoginService#reload} で読み直す）。
     *
     * @return ログインしている人
     */
    CurrentUser currentUser() {
        return currentUser;
    }

    /**
     * ログインに使った ID サービスのアカウント ID を返す。
     *
     * @return アカウント ID。この項目を足す前に保存されたセッションなど、分からなければ {@code null}
     */
    String idpSubject() {
        return idpSubject;
    }

    /**
     * 認証の名前を返す。
     *
     * @return 「テナントコード/ユーザー ID」
     */
    @Override
    public String getName() {
        return currentUser.tenant().tenantCode() + "/" + currentUser.userId();
    }
}
