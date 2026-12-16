package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.servlet.http.Cookie;

import net.mayuzumi.ams.IntegrationTestBase;

/** デモ用のログイン（方式が DEMO の ID サービス。DemoLoginController） */
class DemoLoginIntegrationTest extends IntegrationTestBase {

    // OTHER をデモ用のテナントにする：ボタンは 2 つ（oadm に結び付けたものと、だれにも結び付けていないもの）
    @BeforeEach
    void demoIdps() {
        jdbc.sql("""
                INSERT INTO t_tenant_idps
                  (tenant_code, idp_code, idp_type, idp_name, display_order, issuer_uri, client_id, subject_claim, match_type)
                VALUES ('OTHER', 'DEMO_ADMIN', 'DEMO', '管理者として試す', 1, 'urn:mayu-ams:demo', 'demo', 'sub', 'SUBJECT'),
                       ('OTHER', 'DEMO_NOBODY', 'DEMO', 'だれもいない', 2, 'urn:mayu-ams:demo', 'demo', 'sub', 'SUBJECT')
                """).update();
        jdbc.sql("""
                INSERT INTO t_user_identities (tenant_code, user_id, idp_code, idp_subject, linked_at)
                VALUES ('OTHER', 'oadm', 'DEMO_ADMIN', 'demo', NOW())
                """).update();
    }

    @Test
    void loginPageShowsDemoButtonsAsPostForms() throws Exception {
        mvc.perform(get("/login/OTHER")).andExpect(status().isOk())
                .andExpect(content().string(containsString("デモ用のアカウントで試す")))
                .andExpect(content().string(containsString("method=\"post\" action=\"/login/OTHER/demo/DEMO_ADMIN\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("<span class=\"demo-title\">管理者として試す</span>")))
                // OIDC のボタンがないテナントでは、「アカウントを選んで…」も「ログインの方法が設定されていません」も出さない
                .andExpect(content().string(not(containsString("アカウントを選んでログインしてください"))))
                .andExpect(content().string(not(containsString("ログインの方法が設定されていません"))));
        // DEMO の行のないテナントには、デモのボタンを出さない
        mvc.perform(get("/login/NEEC")).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("デモ用のアカウントで試す"))))
                .andExpect(content().string(containsString("アカウントを選んでログインしてください")));
    }

    /** ログイン画面を開いてセッションを作り、その SESSION の cookie を返す */
    private Cookie loginPageSession() throws Exception {
        Cookie cookie = mvc.perform(get("/login/OTHER")).andExpect(status().isOk())
                .andReturn().getResponse().getCookie("SESSION");
        assertThat(cookie).isNotNull();
        return cookie;
    }

    /** デモのボタンでログインし、ログインしたあとの SESSION の cookie を返す */
    private Cookie demoLogin(Cookie before) throws Exception {
        Cookie after = mvc.perform(post("/login/OTHER/demo/DEMO_ADMIN").cookie(before).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"))
                .andReturn().getResponse().getCookie("SESSION");
        assertThat(after).isNotNull();
        return after;
    }

    @Test
    void demoButtonLogsInAsLinkedUser() throws Exception {
        Cookie before = loginPageSession();
        Cookie after = demoLogin(before);
        // ログインの前のセッション ID は使い続けさせない
        assertThat(after.getValue()).isNotEqualTo(before.getValue());
        mvc.perform(get("/").cookie(before)).andExpect(redirectedUrl("/login"));
        // ログインしたあとのセッションでトップ画面が開け、結び付いたユーザーとして表示される
        mvc.perform(get("/").cookie(after)).andExpect(status().isOk())
                .andExpect(content().string(containsString("<span>他校（他校の管理者）</span>")))
                .andExpect(content().string(containsString("<dd>管理者として試す</dd>")));
        assertThat(count("""
                SELECT COUNT(*) FROM t_user_identities
                 WHERE tenant_code = 'OTHER' AND user_id = 'oadm' AND last_login_at IS NOT NULL
                """)).isEqualTo(1);
    }

    @Test
    void loginEndsWhenDemoIdentityIsRemoved() throws Exception {
        Cookie session = demoLogin(loginPageSession());
        mvc.perform(get("/").cookie(session)).andExpect(status().isOk());
        jdbc.sql("DELETE FROM t_user_identities WHERE tenant_code = 'OTHER' AND idp_code = 'DEMO_ADMIN'").update();
        mvc.perform(get("/").cookie(session)).andExpect(redirectedUrl("/login/OTHER"));
    }

    @Test
    void demoButtonWithoutLinkedUserFails() throws Exception {
        mvc.perform(post("/login/OTHER/demo/DEMO_NOBODY").with(csrf()))
                .andExpect(redirectedUrl("/login/OTHER?failed=1"));
    }

    @Test
    void demoLoginNeedsCsrfToken() throws Exception {
        Cookie session = loginPageSession();
        mvc.perform(post("/login/OTHER/demo/DEMO_ADMIN").cookie(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?expired=1"));
        assertThat(count("SELECT COUNT(*) FROM t_user_identities WHERE last_login_at IS NOT NULL")).isZero();
    }

    @Test
    void onlyRegisteredDemoIdpsCanBeUsed() throws Exception {
        // OIDC の ID サービスは、デモのログインには使えない
        mvc.perform(post("/login/NEEC/demo/GOOGLE").with(csrf())).andExpect(status().isNotFound());
        // ないテナント・ID サービス
        mvc.perform(post("/login/NOPE/demo/DEMO_ADMIN").with(csrf())).andExpect(status().isNotFound());
        mvc.perform(post("/login/OTHER/demo/NOPE").with(csrf())).andExpect(status().isNotFound());
        // DB の照合順序では同じとみなされる、別の書き方
        mvc.perform(post("/login/other/demo/DEMO_ADMIN").with(csrf())).andExpect(status().isNotFound());
        mvc.perform(post("/login/OTHER/demo/demo_admin").with(csrf())).andExpect(status().isNotFound());
        // 別のテナントの DEMO は使えない
        mvc.perform(post("/login/NEEC/demo/DEMO_ADMIN").with(csrf())).andExpect(status().isNotFound());
    }
    // ---- ユーザーの管理の画面から、デモ用のユーザーとの結び付きを壊させない ----

    /** OTHER のもう 1 人の管理者（デモを試す人が、デモ用の管理者とは別の管理者で操作したとき） */
    private void addSecondAdmin() {
        jdbc.sql("INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name) "
                + "VALUES ('OTHER', 'oadm2', 'ADMIN', '他校', '管理二')").update();
    }

    @Test
    void demoUserDetailHidesRoleChangeAndDeletion() throws Exception {
        addSecondAdmin();
        mvc.perform(get("/users/oadm").with(TestLogin.as("OTHER", "oadm2"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("役割（デモ用のユーザーの役割は変えられません）")))
                .andExpect(content().string(containsString("<option value=\"STAFF\" disabled=\"disabled\">")))
                .andExpect(content().string(containsString("デモ用のユーザーは削除できません。")))
                .andExpect(content().string(not(containsString("このユーザーを削除"))))
                // デモ用のログインの登録は表に出すが、削除のチェックボックスは出さない
                .andExpect(content().string(containsString("<td>管理者として試す</td>")))
                .andExpect(content().string(not(containsString("value=\"DEMO_ADMIN\""))))
                // デモ用のログインは、アカウントを登録する欄に出さない
                .andExpect(content().string(not(containsString("だれもいない のアカウントを登録"))));
        // デモ用のログインが結び付いていないユーザーは、今までどおり
        mvc.perform(get("/users/oadm2").with(TestLogin.as("OTHER", "oadm"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("このユーザーを削除")))
                .andExpect(content().string(not(containsString("デモ用のユーザー"))));
    }

    @Test
    void demoUserRoleCannotBeChanged() throws Exception {
        addSecondAdmin();
        mvc.perform(post("/users/oadm").with(TestLogin.as("OTHER", "oadm2")).with(csrf())
                        .param("role", "STAFF").param("familyName", "他校").param("givenName", "管理"))
                .andExpect(flash().attribute("message", "デモ用のユーザーの役割は変えられません。"));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE tenant_code = 'OTHER' AND user_id = 'oadm' AND role_code = 'ADMIN'"))
                .isEqualTo(1);
        // 役割を変えなければ、名前は変えられる
        mvc.perform(post("/users/oadm").with(TestLogin.as("OTHER", "oadm2")).with(csrf())
                        .param("role", "ADMIN").param("familyName", "デモ").param("givenName", "管理"))
                .andExpect(flash().attribute("message", "変更しました。"));
    }

    @Test
    void demoUserCannotBeDeleted() throws Exception {
        addSecondAdmin();
        mvc.perform(post("/users/oadm/delete").with(TestLogin.as("OTHER", "oadm2")).with(csrf()))
                .andExpect(redirectedUrl("/users/oadm"))
                .andExpect(flash().attribute("message", "デモ用のユーザーは削除できません。"));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE tenant_code = 'OTHER' AND user_id = 'oadm'")).isEqualTo(1);
    }

    @Test
    void demoIdentityCannotBeRemovedOrAdded() throws Exception {
        addSecondAdmin();
        mvc.perform(post("/users/oadm/identities/selected/delete").with(TestLogin.as("OTHER", "oadm2")).with(csrf())
                        .param("idpCodes", "DEMO_ADMIN"))
                .andExpect(flash().attribute("message", containsString("デモ用のユーザーのログインの登録は削除できません。")));
        assertThat(count("SELECT COUNT(*) FROM t_user_identities WHERE tenant_code = 'OTHER' AND idp_code = 'DEMO_ADMIN'"))
                .isEqualTo(1);
        // デモ用のユーザーに結び付けたほかの ID サービス（実演用の Google など）も消せない。画面に削除のチェックボックスも出さない
        jdbc.sql("""
                INSERT INTO t_tenant_idps
                  (tenant_code, idp_code, idp_type, idp_name, display_order, issuer_uri, client_id, subject_claim, match_type)
                VALUES ('OTHER', 'SHOWCASE', 'GOOGLE', '実演用', 3, 'https://accounts.google.com', 'c', 'sub', 'SUBJECT')
                """).update();
        jdbc.sql("INSERT INTO t_user_identities (tenant_code, user_id, idp_code, idp_subject) VALUES ('OTHER', 'oadm', 'SHOWCASE', 's1')")
                .update();
        mvc.perform(post("/users/oadm/identities/selected/delete").with(TestLogin.as("OTHER", "oadm2")).with(csrf())
                        .param("idpCodes", "SHOWCASE"))
                .andExpect(flash().attribute("message", containsString("デモ用のユーザーのログインの登録は削除できません。")));
        assertThat(count("SELECT COUNT(*) FROM t_user_identities WHERE tenant_code = 'OTHER' AND idp_code = 'SHOWCASE'"))
                .isEqualTo(1);
        mvc.perform(get("/users/oadm").with(TestLogin.as("OTHER", "oadm2")))
                .andExpect(content().string(not(containsString("name=\"idpCodes\""))));
        // ほかのユーザーに、デモ用のログインを付けられない
        mvc.perform(post("/users/oadm2/identities").with(TestLogin.as("OTHER", "oadm")).with(csrf())
                        .param("idpCode", "DEMO_NOBODY").param("value", "demo"))
                .andExpect(status().isNotFound());
        assertThat(count("SELECT COUNT(*) FROM t_user_identities WHERE tenant_code = 'OTHER' AND idp_code = 'DEMO_NOBODY'"))
                .isZero();
        // CSV ファイルの欄にも出さない
        mvc.perform(get("/users/upload/template").with(TestLogin.as("OTHER", "oadm"))).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("DEMO"))))
                .andExpect(content().string(not(containsString("試す"))));
    }
}
