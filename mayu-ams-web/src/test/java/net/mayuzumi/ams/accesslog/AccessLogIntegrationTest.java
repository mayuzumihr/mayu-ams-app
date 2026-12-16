package net.mayuzumi.ams.accesslog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import jakarta.servlet.http.Cookie;
import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/** アクセスログ（t_access_logs）の記録と、その画面（/access-logs） */
class AccessLogIntegrationTest extends IntegrationTestBase {

    private List<Map<String, Object>> logs(String tenant) {
        return jdbc.sql("SELECT * FROM t_access_logs WHERE tenant_code = ? ORDER BY log_id")
                .param(tenant).query().listOfRows();
    }

    // OTHER にデモのボタンを 1 つ置き、oadm に結び付ける
    private void demoButton() {
        jdbc.sql("""
                INSERT INTO t_tenant_idps
                  (tenant_code, idp_code, idp_type, idp_name, display_order, issuer_uri, client_id, subject_claim, match_type)
                VALUES ('OTHER', 'DEMO_ADMIN', 'DEMO', '管理者として試す', 1, 'urn:mayu-ams:demo', 'demo', 'sub', 'SUBJECT')
                """).update();
        jdbc.sql("INSERT INTO t_user_identities (tenant_code, user_id, idp_code, idp_subject) "
                + "VALUES ('OTHER', 'oadm', 'DEMO_ADMIN', 'demo')").update();
    }

    @Test
    void demoLoginAndViewsAreRecordedPerSession() throws Exception {
        demoButton();
        // ログインの前の画面は記録しない
        Cookie before = mvc.perform(get("/login/OTHER")).andReturn().getResponse().getCookie("SESSION");
        Cookie session = mvc.perform(post("/login/OTHER/demo/DEMO_ADMIN").cookie(before).with(csrf()))
                .andExpect(redirectedUrl("/")).andReturn().getResponse().getCookie("SESSION");
        mvc.perform(get("/").cookie(session)).andExpect(status().isOk());
        mvc.perform(get("/lectures").cookie(session)).andExpect(status().isOk());

        List<Map<String, Object>> rows = logs("OTHER");
        assertThat(rows).extracting(r -> r.get("event_type") + " " + r.get("http_method") + " " + r.get("path_pattern"))
                .containsExactly("LOGIN POST /login/{tenantCode}/demo/{idpCode}", "VIEW GET /", "VIEW GET /lectures");
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.get("user_id")).isEqualTo("oadm");
            assertThat(r.get("role_code")).isEqualTo("ADMIN");
            assertThat(r.get("idp_code")).isEqualTo("DEMO_ADMIN");
        });
        // ログインのあとのセッションで数える（同じ訪問は同じ印。セッション ID そのものは入れない）
        assertThat(rows).extracting(r -> r.get("session_hash")).containsOnly(rows.get(0).get("session_hash"));
        assertThat((String) rows.get(0).get("session_hash")).hasSize(16).isNotEqualTo(session.getValue());
        assertThat(logs("NEEC")).isEmpty();
    }

    @Test
    void pathPatternHasNoValuesAndChangesAreRecorded() throws Exception {
        mvc.perform(get("/students/S00000001?q=山田").with(TestLogin.as("NEEC", "adm"))).andExpect(status().isOk());
        postAs("adm", "/users/tch", "role", "TEACHER", "familyName", "教員", "givenName", "一郎")
                .andExpect(status().is3xxRedirection());
        // 見られない画面も、結果（403）とともに記録する
        mvc.perform(get("/users").with(TestLogin.as("NEEC", "tch"))).andExpect(status().isForbidden());

        assertThat(logs("NEEC")).extracting(r -> r.get("user_id") + " " + r.get("event_type") + " " + r.get("http_method")
                + " " + r.get("path_pattern") + " " + r.get("http_status"))
                .containsExactly("adm VIEW GET /students/{studentCode} 200",
                        "adm CHANGE POST /users/{userId} 302",
                        "tch VIEW GET /users 403");
        // 学籍番号・ユーザー ID の値や、検索の言葉は入れない
        assertThat(count("SELECT COUNT(*) FROM t_access_logs WHERE path_pattern LIKE '%S0000%' OR path_pattern LIKE '%山田%'"
                + " OR path_pattern LIKE '%tch%'")).isZero();
    }

    @Test
    void backgroundRequestsAreNotRecorded() throws Exception {
        mvc.perform(get("/session").with(TestLogin.as("NEEC", "adm")));
        mvc.perform(get("/lectures").header(AccessLogInterceptor.PREFETCH_HEADER, "1").with(TestLogin.as("NEEC", "adm")))
                .andExpect(status().isOk());
        mvc.perform(get("/css/app.css").with(TestLogin.as("NEEC", "adm"))).andExpect(status().isOk());
        mvc.perform(get("/login/NEEC")).andExpect(status().isOk());
        assertThat(count("SELECT COUNT(*) FROM t_access_logs")).isZero();
    }

    @Test
    void oldLogsAreDeletedOnLoginInThatTenantOnly() throws Exception {
        demoButton();
        jdbc.sql("""
                INSERT INTO t_access_logs (tenant_code, accessed_at, user_id, event_type, http_method, path_pattern, http_status)
                VALUES ('OTHER', NOW() - INTERVAL 181 DAY, 'old', 'VIEW', 'GET', '/', 200),
                       ('OTHER', NOW() - INTERVAL 179 DAY, 'recent', 'VIEW', 'GET', '/', 200),
                       ('NEEC', NOW() - INTERVAL 181 DAY, 'old', 'VIEW', 'GET', '/', 200)
                """).update();
        mvc.perform(post("/login/OTHER/demo/DEMO_ADMIN").with(csrf())).andExpect(redirectedUrl("/"));
        assertThat(logs("OTHER")).extracting(r -> r.get("user_id")).containsExactly("recent", "oadm");
        assertThat(logs("NEEC")).hasSize(1);
    }

    @Test
    void screenShowsSummaryAndListForAdminsOnly() throws Exception {
        jdbc.sql("""
                INSERT INTO t_access_logs (tenant_code, session_hash, user_id, role_code, idp_code, event_type,
                                           http_method, path_pattern, http_status) VALUES
                  ('NEEC', 'aaaaaaaaaaaaaaaa', 'tch', 'TEACHER', 'GOOGLE', 'LOGIN', 'GET', '/login/oauth2/code/{registrationId}', 200),
                  ('NEEC', 'aaaaaaaaaaaaaaaa', 'tch', 'TEACHER', 'GOOGLE', 'VIEW', 'GET', '/lectures/{lectureCode}', 200),
                  ('NEEC', 'aaaaaaaaaaaaaaaa', 'tch', 'TEACHER', 'GOOGLE', 'CHANGE', 'POST', '/lectures/{lectureCode}/attendances', 302),
                  ('OTHER', 'bbbbbbbbbbbbbbbb', 'oadm', 'ADMIN', NULL, 'VIEW', 'GET', '/other-tenant-screen', 200)
                """).update();
        String page = mvc.perform(get("/access-logs").with(TestLogin.as("NEEC", "adm"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(page)
                // ログインの方法は、ID サービスの表示名で数える
                .contains("<td>Google</td><td class=\"num\">1</td>")
                .contains("<code>/lectures/{lectureCode}</code>")
                .contains("<code>POST /lectures/{lectureCode}/attendances</code>")
                .contains("<span class=\"note\"> 教員 一郎</span>")
                .contains("<td>変更</td>")
                // ほかのテナントの記録は出さない
                .doesNotContain("other-tenant-screen");
        // メニューに出る
        assertThat(page).contains("href=\"/access-logs\"");

        // システム管理者（レベル 1）だけ
        mvc.perform(get("/access-logs").with(TestLogin.as("NEEC", "stf"))).andExpect(status().isForbidden());
        mvc.perform(get("/").with(TestLogin.as("NEEC", "stf")))
                .andExpect(content().string(not(containsString("href=\"/access-logs\""))));

        // 種類・ユーザーで絞る
        mvc.perform(get("/access-logs").param("type", "CHANGE").with(TestLogin.as("NEEC", "adm")))
                .andExpect(content().string(containsString("<td>変更</td>")))
                .andExpect(content().string(not(containsString("<td>閲覧</td>"))));
        mvc.perform(get("/access-logs").param("userId", "nobody").with(TestLogin.as("NEEC", "adm")))
                .andExpect(content().string(containsString("条件に合う記録はありません。")));
    }

    @Test
    void wrongPeriodFallsBackToDefault() throws Exception {
        for (String[] period : new String[][] { { "2026-13-01", "2026-12-01" }, { "2026-12-10", "2026-12-01" },
                { "2024-01-01", "2026-12-01" } }) {
            mvc.perform(get("/access-logs").param("from", period[0]).param("to", period[1])
                            .with(TestLogin.as("NEEC", "adm")))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("期間の指定が正しくないため")));
        }
    }
}
