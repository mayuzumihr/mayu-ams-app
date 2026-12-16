package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.tenant.LoginController.LoginButton;

/** ログイン画面のボタンの表示名を、本体と末尾の（…）に分ける（デモのボタンの 2 行の表示）。 */
class LoginButtonTest {

    private static LoginButton button(String name) {
        return new LoginButton(name, "DEMO", "/login/DEMO/demo/X", null);
    }

    @Test
    void trailingParenthesesBecomeTheSecondLine() {
        LoginButton b = button("システム管理者として試す（レベル 1：すべての操作）");
        assertThat(b.title()).isEqualTo("システム管理者として試す");
        assertThat(b.detail()).isEqualTo("レベル 1：すべての操作");
    }

    @Test
    void namesWithoutTrailingParenthesesAreShownAsTheyAre() {
        for (String name : new String[] { "管理者として試す", "（架空）の学校", "管理者（", "管理者（）", "（すべて）",
                "管理者（すべて）として試す" }) {
            LoginButton b = button(name);
            assertThat(b.title()).as(name).isEqualTo(name);
            assertThat(b.detail()).as(name).isNull();
        }
    }
}
