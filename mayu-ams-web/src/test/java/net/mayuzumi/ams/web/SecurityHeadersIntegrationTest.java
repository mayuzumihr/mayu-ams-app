package net.mayuzumi.ams.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.IntegrationTestBase;

/** ブラウザー向けのセキュリティのヘッダー（CSP など）と、確認のダイアログ・コメントの出し方 */
class SecurityHeadersIntegrationTest extends IntegrationTestBase {

    @Test
    void securityHeadersAreSentWithAndWithoutLogin() throws Exception {
        // ログインの前の画面・ログインしたあとの画面・ログイン画面へのリダイレクトのどれにも付く
        for (var result : new org.springframework.test.web.servlet.ResultActions[] {
                mvc.perform(get("/login/NEEC")).andExpect(status().isOk()),
                getAs("adm", "/lectures").andExpect(status().isOk()),
                mvc.perform(get("/lectures")).andExpect(status().is3xxRedirection()) }) {
            result.andExpect(header().string("Content-Security-Policy", SecurityHeaders.CONTENT_SECURITY_POLICY))
                    .andExpect(header().string("Referrer-Policy", "same-origin"))
                    .andExpect(header().string("Permissions-Policy", SecurityHeaders.PERMISSIONS_POLICY))
                    .andExpect(header().string("X-Frame-Options", "DENY"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("Cross-Origin-Opener-Policy", "same-origin"))
                    .andExpect(header().string("Cross-Origin-Resource-Policy", "same-origin"));
        }
        // スクリプト・CSS は、このアプリのファイルだけ（HTML の中に書いたものは動かさない）
        org.assertj.core.api.Assertions.assertThat(SecurityHeaders.CONTENT_SECURITY_POLICY)
                .contains("script-src 'self';", "style-src 'self';", "object-src 'none'", "frame-ancestors 'none'")
                .doesNotContain("unsafe-inline", "unsafe-eval", "*");
    }

    @Test
    void confirmDialogsUseDataAttributesAndCommentsAreNotSent() throws Exception {
        // 1 件だけを削除するボタンの確認は、HTML の onclick・onsubmit ではなく、confirm.js が data-confirm-* の文で出す
        getAs("adm", "/lectures/L000000001")
                .andExpect(content().string(containsString("data-confirm-submit=\"この講義を削除しますか？\"")))
                .andExpect(content().string(containsString("<script src=\"/js/confirm.js\"></script>")))
                .andExpect(content().string(not(containsString("onsubmit="))))
                .andExpect(content().string(not(containsString("onclick="))))
                // テンプレートのコメントは画面に出さない
                .andExpect(content().string(not(containsString("<!--"))));
        getAs("adm", "/students/S00000001")
                .andExpect(content().string(containsString("data-confirm-submit=\"この学生を削除しますか？\"")))
                .andExpect(content().string(containsString("data-confirm-click=\"この年度の属性を削除しますか？\"")))
                .andExpect(content().string(not(containsString("<!--"))));
        getAs("adm", "/users/tch2")
                .andExpect(content().string(containsString("data-confirm-submit=\"このユーザーを削除しますか？\"")))
                .andExpect(content().string(not(containsString("<!--"))));
        mvc.perform(get("/login/NEEC")).andExpect(content().string(not(containsString("<!--"))));
    }
}
