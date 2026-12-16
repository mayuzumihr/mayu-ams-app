package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import jakarta.servlet.http.Cookie;
import net.mayuzumi.ams.IntegrationTestBase;

/** デモ用のテナントの初期データ（db/demo-data.sql）。何度流してもよいこと、ほかのテナントに触れないこと、デモのボタンでログインできること */
class DemoDataIntegrationTest extends IntegrationTestBase {

    @Autowired
    private DataSource dataSource;

    private void loadDemoData() {
        run("../db/demo-data.sql");
    }

    private void run(String path) {
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(new FileSystemResource(path));
        populator.setSqlScriptEncoding("UTF-8");
        populator.execute(dataSource);
    }

    @Test
    void schemaPatchAddsDemoTypeToOldDatabase() {
        // 方式 DEMO を足す前の DB（確認制約は OIDC と SAML だけ）にする
        jdbc.sql("DELETE FROM t_tenant_idp_types WHERE idp_type = 'DEMO'").update();
        jdbc.sql("ALTER TABLE t_tenant_idp_types DROP CHECK chk_tenant_idp_types_protocol, "
                + "ADD CONSTRAINT chk_tenant_idp_types_protocol CHECK (protocol IN ('OIDC','SAML'))").update();
        // 何度流してもよい
        run("../db/patches/2026-12-16-demo-idp-type.sql");
        run("../db/patches/2026-12-16-demo-idp-type.sql");
        assertThat(count("SELECT COUNT(*) FROM t_tenant_idp_types WHERE idp_type = 'DEMO' AND protocol = 'DEMO'"))
                .isEqualTo(1);
        // そのあと、デモのデータを入れられる
        loadDemoData();
        assertThat(demoCount("t_tenant_idps")).isEqualTo(6);
    }

    private int demoCount(String table) {
        return count("SELECT COUNT(*) FROM " + table + " WHERE tenant_code = 'DEMO'");
    }

    @Test
    void loadsTwiceWithoutTouchingOtherTenants() {
        Map<String, String> before = dbFingerprint();
        loadDemoData();
        Map<String, String> once = dbFingerprint();
        loadDemoData();
        // 2 回目も同じ内容（決まった乱数と、流した日から決まる日付だけを使う）
        assertThat(dbFingerprint()).isEqualTo(once);

        assertThat(demoCount("t_user_roles")).isEqualTo(6);
        assertThat(demoCount("t_tenant_idps")).isEqualTo(6);
        assertThat(demoCount("t_user_identities")).isEqualTo(6);
        assertThat(demoCount("t_students")).isEqualTo(48);
        assertThat(demoCount("t_lectures")).isEqualTo(12);
        assertThat(demoCount("t_enrollments")).isEqualTo(12 * 8);
        assertThat(demoCount("t_lecture_periods")).isEqualTo(12 * 12);
        assertThat(demoCount("t_attendances")).isEqualTo(12 * 12 * 8);
        // 過去の時限は入力済み、今日から先は未入力
        assertThat(count("SELECT COUNT(*) FROM t_attendances WHERE tenant_code = 'DEMO' AND lecture_date < CURDATE() - INTERVAL 7 DAY"
                + " AND status_code = '000'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_attendances WHERE tenant_code = 'DEMO' AND lecture_date >= CURDATE()"
                + " AND status_code <> '000'")).isZero();

        // ほかのテナント（NEEC・OTHER）の行は変わらない
        for (String table : before.keySet()) {
            if (table.equals("t_tenants") || table.equals("t_tenant_idp_types")) { // テナントの表と、テナントに共通の表
                continue;
            }
            assertThat(count("SELECT COUNT(*) FROM " + table + " WHERE tenant_code <> 'DEMO'"))
                    .as(table).isEqualTo(Integer.parseInt(before.get(table).split(":")[0]));
        }
        assertThat(count("SELECT COUNT(*) FROM t_tenants")).isEqualTo(3);
    }

    @Test
    void everyDemoButtonLogsIn() throws Exception {
        loadDemoData();
        String page = mvc.perform(get("/login/DEMO")).andExpect(status().isOk())
                .andExpect(content().string(containsString("デモ情報専門学校（架空）")))
                .andReturn().getResponse().getContentAsString();
        // ボタンの表示名は、役割（1 行目）とレベルの説明（2 行目）に分けて出す（長い名前を折り返すため）
        assertThat(page).contains("<span class=\"demo-title\">システム管理者として試す</span>")
                .contains("<span class=\"demo-detail\">レベル 1：すべての操作</span>")
                .contains("login-wide");
        String[][] buttons = {
                { "DEMO_ADMIN", "システム管理者" }, { "DEMO_STAFF", "教務課職員" }, { "DEMO_CHIEF", "学科長" },
                { "DEMO_HOMEROOM", "担任教員" }, { "DEMO_TEACHER", "一般教員" }, { "DEMO_PARTTIME", "非常勤講師" } };
        for (String[] b : buttons) {
            assertThat(page).contains("action=\"/login/DEMO/demo/" + b[0] + "\"");
            Cookie session = mvc.perform(get("/login/DEMO")).andReturn().getResponse().getCookie("SESSION");
            Cookie loggedIn = mvc.perform(post("/login/DEMO/demo/" + b[0]).cookie(session).with(csrf()))
                    .andExpect(redirectedUrl("/"))
                    .andReturn().getResponse().getCookie("SESSION");
            mvc.perform(get("/").cookie(loggedIn)).andExpect(status().isOk())
                    .andExpect(content().string(containsString("（" + b[1] + "）")));
            mvc.perform(get("/lectures").cookie(loggedIn)).andExpect(status().isOk());
        }
    }

    @Test
    void levelsShowDifferentLectures() throws Exception {
        loadDemoData();
        // レベル 5（一般教員）は担当の講義だけ、レベル 1 はすべて
        mvc.perform(get("/lectures").with(TestLogin.as("DEMO", "demo.teacher"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("プログラミング基礎")))
                .andExpect(content().string(not(containsString("簿記入門"))));
        mvc.perform(get("/lectures").with(TestLogin.as("DEMO", "demo.admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("プログラミング基礎")))
                .andExpect(content().string(containsString("簿記入門")));
        // レベル 1 だけが、ユーザーの管理と役割の設定を開ける
        mvc.perform(get("/users").with(TestLogin.as("DEMO", "demo.admin"))).andExpect(status().isOk());
        mvc.perform(get("/settings/roles").with(TestLogin.as("DEMO", "demo.admin"))).andExpect(status().isOk());
        mvc.perform(get("/users").with(TestLogin.as("DEMO", "demo.staff"))).andExpect(status().isForbidden());
    }
}
