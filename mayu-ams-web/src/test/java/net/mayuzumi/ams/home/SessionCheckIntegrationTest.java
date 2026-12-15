package net.mayuzumi.ams.home;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import net.mayuzumi.ams.IntegrationTestBase;

/**
 * ログインが続いているかの問い合わせ（{@code GET /session}。{@code session-watch.js} が、同じブラウザーのほかの画面でログアウトしたとき・
 * タブに戻ってきたときに問い合わせる）
 */
class SessionCheckIntegrationTest extends IntegrationTestBase {

    @Test
    void answersOnlyWhileLoggedIn() throws Exception {
        // ログインしていれば 204（中身なし）
        getAs("adm", "/session").andExpect(status().isNoContent()).andExpect(content().string(""));
        getAs("tch", "/session").andExpect(status().isNoContent());

        // ログインしていなければ、ほかの URL と同じくログイン画面へ（画面は fetch の redirect: 'manual' で opaqueredirect として受ける）
        MockHttpServletResponse anonymous = mvc.perform(get("/session")).andReturn().getResponse();
        assertThat(anonymous.getStatus()).isEqualTo(302);
        assertThat(anonymous.getRedirectedUrl()).endsWith("/login");
    }

    @Test
    void layoutLoadsTheWatchOnlyForLoggedInScreens() throws Exception {
        // ログインしている画面（上部のメニューがある画面）で読み込む
        for (String url : new String[] { "/", "/lectures", "/students", "/lists" }) {
            String page = getAs("adm", url).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(page).as(url).contains("/js/session-watch.js");
        }
        // ログイン画面では読み込まない（/js/** はログインが要る）
        String login = mvc.perform(get("/login/NEEC")).andReturn().getResponse().getContentAsString();
        assertThat(login).doesNotContain("/js/session-watch.js");
    }
}
