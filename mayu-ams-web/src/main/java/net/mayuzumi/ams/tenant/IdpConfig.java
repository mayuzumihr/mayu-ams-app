package net.mayuzumi.ams.tenant;

/**
 * テナントの ID サービスの設定（{@code t_tenant_idps} の 1 行と、その種類の {@code t_tenant_idp_types}）。
 *
 * <p>ログインの画面のボタンと、OIDC のクライアントの登録（{@link DbClientRegistrationRepository}）、
 * ログインしたときの本人の確認（{@link LoginService}）に使う。クライアントシークレットの値そのものは持たない。
 *
 * @param idpCode              ID サービスのコード（{@code idp_code}。テナントの中で一意）
 * @param idpType              ID サービスの種類（{@code idp_type}。GOOGLE など）
 * @param protocol             方式（{@code t_tenant_idp_types.protocol}。OIDC、SAML、デモ用の DEMO）
 * @param idpName              ログイン画面のボタンの表示名（{@code idp_name}）
 * @param displayOrder         ボタンの表示順（{@code display_order}）
 * @param issuerUri            issuer の URI（{@code issuer_uri}。SAML はメタデータの URI）
 * @param clientId             クライアント ID（{@code client_id}）
 * @param clientSecretName     クライアントシークレットを持つ、シークレットの名前（{@code client_secret_name}。値ではない）
 * @param scopes               スコープ（{@code scopes}。空白区切り）
 * @param subjectClaim         アカウント ID の項目（{@code subject_claim}。ふつうは sub）
 * @param matchType            初回照合の方法（{@code match_type}。CLAIM か SUBJECT）
 * @param matchClaim           初回照合に使う項目（{@code match_claim}。email など。SUBJECT のときは {@code null}）
 * @param hostedDomain         Google Workspace のドメイン（{@code settings} の hd）。トークンの hd がこれと一致しなければ断る。なければ {@code null}
 * @param requireEmailVerified 確認済みのメールアドレス（email_verified が true）だけを受け付けるか（{@code settings} の require_email_verified）
 * @param iconName             ログイン画面のボタンのアイコン（{@code t_tenant_idp_types.icon_name}。{@code static/img/idp/} の下のファイル名）。なければ {@code null}
 */
record IdpConfig(String idpCode, String idpType, String protocol, String idpName, int displayOrder,
        String issuerUri, String clientId, String clientSecretName, String scopes,
        String subjectClaim, String matchType, String matchClaim,
        String hostedDomain, boolean requireEmailVerified, String iconName) {

    /**
     * OIDC の ID サービスかを判定する。
     *
     * @return 方式が OIDC なら {@code true}（今のアプリがログインに使えるのは OIDC だけ）
     */
    boolean isOidc() {
        return "OIDC".equals(protocol);
    }

    /**
     * デモ用の ID サービスかを判定する。
     *
     * @return 方式が DEMO なら {@code true}（ID サービスを使わず、決まったユーザーとしてログインさせる。{@link DemoLoginController}）
     */
    boolean isDemo() {
        return "DEMO".equals(protocol);
    }

    /**
     * 初回照合で、ID サービスの項目の値を使うかを判定する。
     *
     * @return 項目（{@link #matchClaim()}）の値で照合するなら {@code true}。
     *         {@code false} なら、事前に登録したアカウント ID だけで照合する
     */
    boolean matchesByClaim() {
        return "CLAIM".equals(matchType);
    }
}
