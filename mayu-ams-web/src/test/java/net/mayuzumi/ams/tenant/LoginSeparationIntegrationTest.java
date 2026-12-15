package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import jakarta.servlet.http.Cookie;
import javax.sql.DataSource;
import net.mayuzumi.ams.IntegrationTestBase;

/**
 * ログインでユーザーがテナントをまたがず、ほかの人にもならないこと（ID サービスとの連動を含む。2026-12-10）。
 *
 * <p>同じ ID サービスの同じアカウント（{@code sub}）・同じメールアドレス・同じユーザー ID が 2 つのテナントにある形で、
 * ログインの処理（{@link LoginService}）とログインの接続の名前の解決（{@link DbClientRegistrationRepository}）を、実際の DB で動かす。
 * ID サービスの画面とトークンの検証（署名・発行者・宛先・nonce・state）は Spring Security のもので、ここでは確かめない。
 */
class LoginSeparationIntegrationTest extends IntegrationTestBase {

    @Autowired
    private LoginService login;

    @Autowired
    private DbClientRegistrationRepository registrations;

    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void loadTwin() {
        // NEEC とまったく同じコードの別テナント TWIN（adm に GOOGLE のアカウント adm@twin.example.jp。まだ結び付いていない）
        new ResourceDatabasePopulator(new ClassPathResource("integration-twin-data.sql")).execute(dataSource);
        jdbc.sql("""
                INSERT INTO t_user_identities (tenant_code, user_id, idp_code, match_value)
                VALUES ('NEEC', 'adm', 'GOOGLE', 'adm@example.jp'), ('NEEC', 'stf', 'GOOGLE', 'shared@example.jp')
                """).update();
    }

    private Optional<CurrentUser> loginVia(String registrationId, String sub, String email) {
        DbClientRegistrationRepository.TenantIdp t = registrations.resolve(registrationId).orElseThrow();
        return login.login(t.tenant(), t.idp(), Map.of("sub", sub, "email", email, "email_verified", true));
    }

    private String linkedSubject(String tenant, String userId) {
        return jdbc.sql("""
                SELECT COALESCE(idp_subject, '') FROM t_user_identities
                 WHERE tenant_code = ? AND user_id = ? AND idp_code = 'GOOGLE'
                """).params(tenant, userId).query(String.class).single();
    }

    @Test
    void firstLoginLinksOnlyInTheTenantOfTheLoginButton() {
        // TWIN のボタンから、NEEC にだけ登録されているメールアドレスで入っても、NEEC のユーザーにはならず、結び付けもしない
        assertThat(loginVia("TWIN.GOOGLE", "sub-X", "adm@example.jp")).isEmpty();
        assertThat(linkedSubject("NEEC", "adm")).isEmpty();
        // NEEC のボタンからなら NEEC の adm になり、NEEC の行だけに結び付く
        CurrentUser neec = loginVia("NEEC.GOOGLE", "sub-X", "adm@example.jp").orElseThrow();
        assertThat(neec.tenant().tenantCode()).isEqualTo("NEEC");
        assertThat(neec.userId()).isEqualTo("adm");
        assertThat(linkedSubject("NEEC", "adm")).isEqualTo("sub-X");
        assertThat(linkedSubject("TWIN", "adm")).isEmpty();
        // 結び付いたアカウントでも、TWIN のボタンからは NEEC に入れない（TWIN の照合の値と違うメールアドレスなら、だれにもならない）
        assertThat(loginVia("TWIN.GOOGLE", "sub-X", "adm@example.jp")).isEmpty();
        assertThat(linkedSubject("TWIN", "adm")).isEmpty();
    }

    @Test
    void sameAccountInTwoTenantsStaysTwoUsers() {
        // 同じアカウント（sub）を、それぞれのテナントで結び付ける
        assertThat(loginVia("NEEC.GOOGLE", "sub-Y", "adm@example.jp")).isPresent();
        CurrentUser twin = loginVia("TWIN.GOOGLE", "sub-Y", "adm@twin.example.jp").orElseThrow();
        assertThat(twin.tenant().tenantCode()).isEqualTo("TWIN");
        // 2 回目からは、ボタンのテナントのユーザーになる（メールアドレスが何であっても、結び付いたアカウントで決まる）
        assertThat(loginVia("NEEC.GOOGLE", "sub-Y", "adm@twin.example.jp").orElseThrow().tenant().tenantCode())
                .isEqualTo("NEEC");
        assertThat(loginVia("TWIN.GOOGLE", "sub-Y", "adm@example.jp").orElseThrow().tenant().tenantCode())
                .isEqualTo("TWIN");
        // 片方の結び付けを消しても、もう片方はそのまま
        jdbc.sql("DELETE FROM t_user_identities WHERE tenant_code = 'NEEC' AND user_id = 'adm'").update();
        assertThat(loginVia("NEEC.GOOGLE", "sub-Y", "adm@example.jp")).isEmpty();
        assertThat(loginVia("TWIN.GOOGLE", "sub-Y", "adm@twin.example.jp")).isPresent();
    }

    @Test
    void anotherPersonsAccountDoesNotBecomeTheUser() {
        // すでに結び付いたユーザーの照合の値（メールアドレス）を、別のアカウントが名乗っても、そのユーザーにはならない
        assertThat(loginVia("NEEC.GOOGLE", "sub-owner", "shared@example.jp").orElseThrow().userId()).isEqualTo("stf");
        assertThat(loginVia("NEEC.GOOGLE", "sub-other", "shared@example.jp")).isEmpty();
        assertThat(linkedSubject("NEEC", "stf")).isEqualTo("sub-owner");
        // 照合の値は大文字・小文字の違いも同じとみなすが、結び付け直しはしない
        assertThat(loginVia("NEEC.GOOGLE", "sub-other", "SHARED@example.jp")).isEmpty();
    }

    @Test
    void loginNamesThatAreNotATenantAndIdpAreRefused() throws Exception {
        // ログインの接続の名前（テナントコード.ID サービスコード）を書き換えても、ないテナント・ID サービスにはならない
        for (String name : new String[] { "NEEC", "NEEC.", ".GOOGLE", "NEEC.GOOGLE.TWIN", "NEEC.TWIN.GOOGLE",
                "OTHER.GOOGLE", "NEEC.GAKUNIN", "NOPE.GOOGLE", "NEEC/GOOGLE", "",
                // DB の照合順序では同じとみなされる別の書き方（ボタンと同じ、登録されている形だけを受け付ける）
                "NEEC.GOOGLE ", "neec.google", "NEEC.google", "ＮＥＥＣ.GOOGLE", "NEEC .GOOGLE" }) {
            assertThat(registrations.findByRegistrationId(name)).as(name).isNull();
            mvc.perform(get("/oauth2/authorization/" + name.replace(" ", "%20")))
                    .andExpect(result -> {
                        // ログインを始めない（ID サービスに移らない）。500 にもしない（2026-12-10 まで 500 だった）
                        assertThat(result.getResponse().getStatus()).as(name).isLessThan(500);
                        assertThat(String.valueOf(result.getResponse().getRedirectedUrl())).as(name)
                                .doesNotContain("accounts.google.com");
                    });
            // ID サービスからの戻りを偽っても、ログインにならず 500 にもならない
            mvc.perform(get("/login/oauth2/code/" + name.replace(" ", "%20")).param("code", "x").param("state", "y"))
                    .andExpect(result -> assertThat(result.getResponse().getStatus()).as(name).isLessThan(500));
        }
        // 正しい名前なら、ID サービスでアカウントを選ぶ画面へ（戻り先は、同じ名前の URL）
        String google = mvc.perform(get("/oauth2/authorization/NEEC.GOOGLE")).andReturn().getResponse().getRedirectedUrl();
        assertThat(google).startsWith("https://accounts.google.com").contains("prompt=select_account")
                .contains("client_id=client").contains("login/oauth2/code/NEEC.GOOGLE");
        // 始めていないログインの戻り（state が合わない）は、ログインにならない
        mvc.perform(get("/login/oauth2/code/NEEC.GOOGLE").param("code", "x").param("state", "forged"))
                .andExpect(result -> assertThat(result.getResponse().getRedirectedUrl()).startsWith("/login"));
        assertThat(registrations.resolve("NEEC.GOOGLE").orElseThrow().tenant().tenantCode()).isEqualTo("NEEC");
        assertThat(registrations.findByRegistrationId("TWIN.GOOGLE").getClientId()).isEqualTo("twin-client");
    }

    @Test
    void sessionOfOneTenantCannotReadTheOtherTenant() throws Exception {
        // ログインしているテナントは、セッションのものだけ（ほかのテナントのユーザー ID でも、そのテナントの画面になる）
        jdbc.sql("UPDATE t_users SET family_name = 'ネークのみ' WHERE tenant_code = 'NEEC' AND user_id = 'adm'").update();
        String page = mvc.perform(get("/users/adm").with(TestLogin.as("TWIN", "adm")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("ツイン").doesNotContain("ネークのみ");
        // TWIN にだけいるユーザーとしては、NEEC に入れない
        jdbc.sql("""
                INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name, email)
                VALUES ('TWIN', 'twinonly', 'ADMIN', 'ツイン', '専用', 'twinonly@twin.example.jp')
                """).update();
        assertThat(mvc.perform(get("/").with(TestLogin.as("NEEC", "twinonly"))).andReturn().getResponse().getStatus())
                .isNotEqualTo(200);
        // テナントの cookie を書き換えても、ログインしているテナントは変わらない
        mvc.perform(get("/users/adm").with(TestLogin.as("TWIN", "adm")).cookie(new Cookie("ams_tenant", "NEEC")))
                .andExpect(status().isOk());
    }

    @Test
    void tenantCookieOnlyLeadsToARegisteredTenantLoginPage() throws Exception {
        mvc.perform(get("/login").cookie(new Cookie("ams_tenant", "twin"))).andExpect(redirectedUrl("/login/TWIN"));
        for (String forged : new String[] { "NOPE", "//evil.example", "NEEC%2F..%2F", "..", "NEEC.GOOGLE" }) {
            mvc.perform(get("/login").cookie(new Cookie("ams_tenant", forged))).andExpect(status().isOk());
        }
    }
}
