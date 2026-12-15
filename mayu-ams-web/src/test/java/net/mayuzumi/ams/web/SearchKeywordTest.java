package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SearchKeywordTest {

    @Test
    void wildcardsAreEscaped() {
        assertThat(SearchKeyword.contains("GM25M2318_")).isEqualTo("%GM25M2318\\_%");
        assertThat(SearchKeyword.contains("100%")).isEqualTo("%100\\%%");
        assertThat(SearchKeyword.contains("a\\b")).isEqualTo("%a\\\\b%");
    }

    @Test
    void controlCharactersBecomeSpaces() {
        // 画面の入力：制御文字（NUL・改行・タブ）と U+2028・U+2029 は空白にし、前後の空白を除く。ない入力は空の文字
        assertThat(SearchKeyword.of(" a\u0000b\r\nc\td e  ")).isEqualTo("a b  c d e");
        assertThat(SearchKeyword.of("\u0000\n")).isEmpty();
        assertThat(SearchKeyword.of(null)).isEmpty();
        // ほかの文字（全角の空白・日本語・記号）は変えない
        assertThat(SearchKeyword.of("山田　太郎 %_")).isEqualTo("山田　太郎 %_");
    }

    @Test
    void halfWidthBecomesFullWidth() {
        assertThat(SearchKeyword.toFullWidth("ビジネススキル2")).isEqualTo("ビジネススキル２");
        assertThat(SearchKeyword.toFullWidth("IT A")).isEqualTo("ＩＴ\u3000Ａ");
    }
}
