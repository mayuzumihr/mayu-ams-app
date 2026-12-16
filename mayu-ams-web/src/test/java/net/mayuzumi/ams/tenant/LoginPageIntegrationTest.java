package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.IntegrationTestBase;

/** ログイン画面のボタンのアイコンと、テナントのロゴ */
class LoginPageIntegrationTest extends IntegrationTestBase {

    @Test
    void faviconIsServedBeforeLogin() throws Exception {
        // ログインしていなくても、タブのアイコンを返す（ログイン画面へ転送しない）
        mvc.perform(get("/favicon.ico")).andExpect(status().isOk());
        mvc.perform(get("/favicon.svg")).andExpect(status().isOk())
                .andExpect(content().string(containsString("<svg")));
        mvc.perform(get("/login/NEEC")).andExpect(status().isOk())
                .andExpect(content().string(containsString("<link rel=\"icon\" href=\"/favicon.svg\" type=\"image/svg+xml\">")));
    }

    @Test
    void googleButtonShowsIcon() throws Exception {
        // ログインの前（認証なし）で、ボタンに Google のアイコンが出る
        mvc.perform(get("/login/NEEC")).andExpect(status().isOk())
                .andExpect(content().string(containsString("<img src=\"/img/idp/google.svg\" alt=\"\"")))
                .andExpect(content().string(containsString("<span>Google</span>")))
                // テンプレートのコメントは画面に出さない
                .andExpect(content().string(not(containsString("アイコンは飾り"))));
        // アイコンの画像も、ログインの前に読める
        mvc.perform(get("/img/idp/google.svg")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("image/svg+xml"));
    }

    @Test
    void iconUrlOnlyForExistingFileWithSafeName() {
        assertThat(LoginController.iconUrl("google.svg")).isEqualTo("/img/idp/google.svg");
        // DB に名前はあるが、まだ画像のない ID サービス
        assertThat(LoginController.iconUrl("microsoft.svg")).isNull();
        assertThat(LoginController.iconUrl(null)).isNull();
        // パスの区切りや、ほかの形は受け付けない
        assertThat(LoginController.iconUrl("../idp/google.svg")).isNull();
        assertThat(LoginController.iconUrl("Google.svg")).isNull();
        assertThat(LoginController.iconUrl("google.png")).isNull();
    }

    @Test
    void tenantLogoReplacesTenantName() throws Exception {
        // ログインの前に、テナント名の見出しの代わりにロゴが出る（代わりの文字はテナント名）。ヘッダーには出さない
        mvc.perform(get("/login/NEEC")).andExpect(status().isOk())
                .andExpect(content().string(containsString(
                        "<h1 class=\"tenant-logo\"><img src=\"/img/tenant/neec/neec-logo.png\" alt=\"日本工学院\"></h1>")))
                .andExpect(content().string(not(containsString("<h1>日本工学院</h1>"))))
                .andExpect(content().string(not(containsString("テナントのロゴがあれば"))));
        mvc.perform(get("/img/tenant/neec/neec-logo.png")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("image/png"));
        // ロゴのないテナントは、今までどおりテナント名を出す
        mvc.perform(get("/login/OTHER")).andExpect(status().isOk())
                .andExpect(content().string(containsString("<h1>別の学校</h1>")))
                .andExpect(content().string(not(containsString("tenant-logo"))));
        // DB に名前はあるが、ロゴのファイルがないときも、テナント名を出す
        jdbc.sql("UPDATE t_tenants SET logo_dir_name = 'other', logo_file_name = 'other-logo.png' WHERE tenant_code = 'OTHER'")
                .update();
        mvc.perform(get("/login/OTHER")).andExpect(status().isOk())
                .andExpect(content().string(containsString("<h1>別の学校</h1>")))
                .andExpect(content().string(not(containsString("tenant-logo"))));
    }

    @Test
    void logoUrlOnlyForExistingFileWithSafeName() {
        assertThat(LoginController.logoUrl("neec", "neec-logo.png")).isEqualTo("/img/tenant/neec/neec-logo.png");
        // 名前はあるが、まだファイルがない
        assertThat(LoginController.logoUrl("neec", "other.png")).isNull();
        assertThat(LoginController.logoUrl("other", "neec-logo.png")).isNull();
        assertThat(LoginController.logoUrl(null, "neec-logo.png")).isNull();
        assertThat(LoginController.logoUrl("neec", null)).isNull();
        // パスの区切りや、ほかの形は受け付けない
        assertThat(LoginController.logoUrl("..", "idp/google.svg")).isNull();
        assertThat(LoginController.logoUrl("neec/..", "neec-logo.png")).isNull();
        assertThat(LoginController.logoUrl("NEEC", "neec-logo.png")).isNull();
        assertThat(LoginController.logoUrl("neec", "neec-logo.jpg")).isNull();
    }
}
