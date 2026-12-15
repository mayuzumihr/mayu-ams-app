package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FormTextTest {

    @Test
    void controlCharactersAreFound() {
        // タブ・改行（LF・CR）・NUL・SOH・DEL・NEL・行の区切り・段落の区切り
        for (int c : new int[] { 0x09, 0x0A, 0x0D, 0x00, 0x01, 0x7F, 0x85, 0x2028, 0x2029 }) {
            String text = "a" + (char) c + "b";
            assertThat(FormText.hasControl(text)).as(Integer.toHexString(c)).isTrue();
        }
        // 全角の空白・半角の空白・絵文字・null は制御文字ではない
        assertThat(FormText.hasControl("英語　会話 A😀")).isFalse();
        assertThat(FormText.hasControl(null)).isFalse();
    }
}
