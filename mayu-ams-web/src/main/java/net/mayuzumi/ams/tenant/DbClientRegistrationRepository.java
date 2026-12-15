package net.mayuzumi.ams.tenant;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.stereotype.Component;

/**
 * ID サービスへの接続の設定を、{@code t_tenant_idps} から作る（Spring Security の {@link ClientRegistrationRepository}）。
 *
 * <p>接続の名前（registrationId）は「テナントコード.ID サービスコード」（例：NEEC.GOOGLE）。
 * 戻り先の URL にこの名前が入るので、戻ってきた時点でテナントと ID サービスが決まる。
 * そのため、テナントコードと ID サービスコードには「.」を使わないこと。
 *
 * <p>接続の設定は、テナントの設定の変更がすぐ反映されるように、毎回 DB から作る。
 * issuer ごとの設定（OIDC の discovery で読み込んだもの）だけは、内容が変わらないので覚えておく。
 * クライアントシークレットは DB に持たず、環境変数で受け取る（Cloud Run では Secret Manager から入れる）。
 * 開発用の起動（local）では使わない。
 */
@Component
@Profile("!local")
class DbClientRegistrationRepository implements ClientRegistrationRepository {

    private static final String REDIRECT_URI = "{baseUrl}/login/oauth2/code/{registrationId}";

    /**
     * 接続の名前から決まるテナントと ID サービス。
     *
     * @param tenant テナント
     * @param idp    ID サービス（OIDC のもの）
     */
    record TenantIdp(TenantContext tenant, IdpConfig idp) {
    }

    private final TenantDirectory tenants;
    private final IdpDirectory idps;
    private final Environment environment;

    // issuer ごとの設定（OIDC の discovery で読み込んだもの）。issuer の内容は変わらないので覚えておく
    private final Map<String, ClientRegistration> providers = new ConcurrentHashMap<>();

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param tenants     テナントを探す部品
     * @param idps        ID サービスを読む部品
     * @param environment 環境変数（クライアントシークレットを読む）
     */
    DbClientRegistrationRepository(TenantDirectory tenants, IdpDirectory idps, Environment environment) {
        this.tenants = tenants;
        this.idps = idps;
        this.environment = environment;
    }

    /**
     * 接続の名前を作る。
     *
     * @param tenant  テナント
     * @param idpCode ID サービスのコード
     * @return 「テナントコード.ID サービスコード」
     */
    static String registrationId(TenantContext tenant, String idpCode) {
        return tenant.tenantCode() + "." + idpCode;
    }

    /**
     * 接続の名前から、テナントと ID サービスを決める。
     *
     * @param registrationId 接続の名前（「テナントコード.ID サービスコード」）
     * <p>名前は、ログイン画面のボタンと同じ、DB に登録されている形だけを受け付ける（2026-12-10）。DB の照合順序は大文字・小文字、
     * 全角、末尾の空白だけが違うコードも同じとみなすので、そのまま探すと {@code NEEC.GOOGLE } のような別の書き方も通るため。
     *
     * @return テナントと ID サービス。名前の形が正しくないとき、テナントか ID サービスがないとき、OIDC でないとき、
     *         登録されている形と 1 文字でも違うときは空
     */
    Optional<TenantIdp> resolve(String registrationId) {
        int dot = registrationId.indexOf('.');
        if (dot <= 0) {
            return Optional.empty();
        }
        String tenantCode = registrationId.substring(0, dot);
        String idpCode = registrationId.substring(dot + 1);
        return tenants.findByCode(tenantCode)
                .flatMap(tenant -> idps.find(tenant, idpCode)
                        .filter(IdpConfig::isOidc)
                        .filter(idp -> registrationId(tenant, idp.idpCode()).equals(registrationId))
                        .map(idp -> new TenantIdp(tenant, idp)));
    }

    /**
     * 接続の名前から、ID サービスへの接続の設定を作る。
     *
     * @param registrationId 接続の名前
     * @return 接続の設定。テナントか ID サービスが決まらなければ {@code null}（Spring Security の決まり）
     * @throws IllegalStateException クライアントシークレットの環境変数がないとき
     */
    @Override
    public ClientRegistration findByRegistrationId(String registrationId) {
        return resolve(registrationId).map(t -> build(registrationId, t.idp())).orElse(null);
    }

    private ClientRegistration build(String registrationId, IdpConfig idp) {
        ClientRegistration provider = providers.computeIfAbsent(idp.issuerUri(),
                issuer -> ClientRegistrations.fromIssuerLocation(issuer)
                        .registrationId("provider")
                        .clientId("provider")
                        .redirectUri(REDIRECT_URI)
                        .build());
        ClientRegistration.Builder builder = ClientRegistration.withClientRegistration(provider)
                .registrationId(registrationId)
                .clientId(idp.clientId())
                .clientName(idp.idpName())
                .redirectUri(REDIRECT_URI)
                .scope(new LinkedHashSet<>(Arrays.asList(
                        (idp.scopes() == null ? "openid" : idp.scopes()).trim().split("\\s+"))));
        if (idp.clientSecretName() != null) {
            builder.clientSecret(secret(idp.clientSecretName()));
        }
        return builder.build();
    }

    // クライアントシークレットは環境変数で受け取る（Cloud Run では Secret Manager から入れる）
    // 名前の対応：ams-google-client-secret → AMS_GOOGLE_CLIENT_SECRET
    private String secret(String secretName) {
        String envName = secretName.toUpperCase(Locale.ROOT).replace('-', '_');
        String value = environment.getProperty(envName);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("環境変数 " + envName + " がありません（シークレット " + secretName + "）");
        }
        return value;
    }
}
