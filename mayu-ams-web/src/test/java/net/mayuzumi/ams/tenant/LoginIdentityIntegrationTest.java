package net.mayuzumi.ams.tenant;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.IntegrationTestBase;

/** ログインのあとのリクエストごとの確認（ID サービスのアカウントの登録）と、ログインなしで開ける health、偽装した転送ヘッダー */
class LoginIdentityIntegrationTest extends IntegrationTestBase {

    @Test
    void loginEndsWhenIdentityIsLinkedToAnotherAccount() throws Exception {
        jdbc.sql("""
                INSERT INTO t_user_identities (tenant_code, user_id, idp_code, match_value, idp_subject)
                VALUES ('NEEC', 'adm', 'GOOGLE', 'adm@example.jp', 'sub-A')
                """).update();
        // ログインに使ったアカウント ID が、今の登録と同じなら通る
        mvc.perform(get("/").with(TestLogin.as("NEEC", "adm", "GOOGLE", "sub-A"))).andExpect(status().isOk());
        // 登録を削除して別のアカウントで結び付け直したあと：前のアカウントのログインは、テナントのログイン画面へ戻す
        jdbc.sql("UPDATE t_user_identities SET idp_subject = 'sub-B' WHERE tenant_code = 'NEEC' AND user_id = 'adm'")
                .update();
        mvc.perform(get("/").with(TestLogin.as("NEEC", "adm", "GOOGLE", "sub-A")))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login/NEEC"));
        mvc.perform(get("/").with(TestLogin.as("NEEC", "adm", "GOOGLE", "sub-B"))).andExpect(status().isOk());
        // アカウント ID を持たないセッション（この確認を入れる前のもの）は、結び付いた登録があれば通る
        mvc.perform(get("/").with(TestLogin.as("NEEC", "adm", "GOOGLE"))).andExpect(status().isOk());
        // 登録がなくなれば、どれも通らない
        jdbc.sql("DELETE FROM t_user_identities WHERE tenant_code = 'NEEC' AND user_id = 'adm'").update();
        mvc.perform(get("/").with(TestLogin.as("NEEC", "adm", "GOOGLE", "sub-B")))
                .andExpect(redirectedUrl("/login/NEEC"));
        mvc.perform(get("/").with(TestLogin.as("NEEC", "adm", "GOOGLE"))).andExpect(redirectedUrl("/login/NEEC"));
    }

    @Test
    void healthShowsOnlyStatusWithoutLogin() throws Exception {
        // /actuator/health はログインなしで開けるので、状態だけを返す（DB の種類やディスクの容量などの詳細は出さない。
        // 詳細を出す設定 show-details: always は、開発用の application-local.yaml にだけある）
        mvc.perform(get("/actuator/health")).andExpect(status().isOk())
                .andExpect(content().string(containsString("\"status\":\"UP\"")))
                .andExpect(content().string(not(containsString("components"))))
                .andExpect(content().string(not(containsString("details"))));
    }

    @Test
    void forgedForwardedHostIsNotUsed() throws Exception {
        // リクエストに付いてきた Forwarded・X-Forwarded-Host のホスト名を、リダイレクト先に使わない
        // （server.forward-headers-strategy が framework だと、だれでも送れるこのヘッダーをそのまま信じ、
        // ログイン画面へのリダイレクトと ID サービスの戻り先が、外のサイトになる）
        String[][] forged = {
                { "Forwarded", "host=evil.example;proto=https" },
                { "X-Forwarded-Host", "evil.example" },
                { "X-Forwarded-Prefix", "//evil.example" } };
        for (String[] h : forged) {
            mvc.perform(get("/").header(h[0], h[1]))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(header().string("Location", not(containsString("evil.example"))));
            mvc.perform(get("/").header(h[0], h[1]).with(TestLogin.as("NEEC", "adm", "GOOGLE", "no-such-subject")))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(header().string("Location", not(containsString("evil.example"))));
        }
    }
}
