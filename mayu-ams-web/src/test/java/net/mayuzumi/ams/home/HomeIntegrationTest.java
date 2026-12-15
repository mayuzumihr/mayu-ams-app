package net.mayuzumi.ams.home;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/** トップ画面の「ログインしているアカウント」 */
class HomeIntegrationTest extends IntegrationTestBase {

    @Test
    void idpIsShownByName() throws Exception {
        // ログインに使った ID サービスは、コードではなく名前（t_tenant_idps.idp_name）で出す。
        // GOOGLE でのログインは、結び付いたアカウントがないと通らないので、先に結び付けておく
        jdbc.sql("""
                INSERT INTO t_user_identities (tenant_code, user_id, idp_code, match_value, idp_subject)
                VALUES ('NEEC', 'adm', 'GOOGLE', 'adm@example.jp', 'adm-sub')
                """).update();
        mvc.perform(get("/").with(TestLogin.as("NEEC", "adm", "GOOGLE")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<dd>Google</dd>")))
                .andExpect(content().string(not(containsString("<dd>GOOGLE</dd>"))));

        // 表にない ID サービス（開発用の LOCAL）は、コードのまま出す
        getAs("adm", "/").andExpect(content().string(containsString("<dd>LOCAL</dd>")));
    }
}
