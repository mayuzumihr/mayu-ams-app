package net.mayuzumi.ams.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class CodeRuleTest {

    private static CodeRule parse(String setting) {
        return CodeRule.parse(setting).orElseThrow();
    }

    @Test
    void singleLength() {
        CodeRule rule = parse("9");
        assertThat(rule.matches("250100001")).isTrue();
        assertThat(rule.matches("2501-0001")).isTrue();
        assertThat(rule.matches("2501_0001")).isTrue();
        assertThat(rule.matches("25010001")).isFalse();
        assertThat(rule.matches("2501000011")).isFalse();
        assertThat(rule.matches("2501.0001")).isFalse();
        assertThat(rule.matches("2501 0001")).isFalse();
        assertThat(rule.maxLength()).isEqualTo(9);
        assertThat(rule.description()).isEqualTo("半角英数字と - _ の 9 文字");
    }

    @Test
    void lengthsFromOne() {
        CodeRule rule = parse("1,2,3,4,5,6,7,8,9,10,11");
        assertThat(rule.matches("K")).isTrue();
        assertThat(rule.matches("KNT5NT104")).isTrue();
        assertThat(rule.matches("GM25M2606R-")).isTrue();
        assertThat(rule.matches("KNT5NT10411")).isTrue();
        assertThat(rule.matches("KNT5NT104111")).isFalse();
        assertThat(rule.matches("")).isFalse();
        assertThat(rule.matches(null)).isFalse();
        assertThat(rule.matches("ＫＮＴ")).isFalse();
        assertThat(rule.matches("KNT/5")).isFalse();
        assertThat(rule.maxLength()).isEqualTo(11);
        assertThat(rule.description()).isEqualTo("半角英数字と - _ の 11 文字以内");
    }

    @Test
    void listedLengths() {
        CodeRule rule = parse("8,9,10,11");
        assertThat(rule.matches("A".repeat(7))).isFalse();
        assertThat(rule.matches("A".repeat(8))).isTrue();
        assertThat(rule.matches("A".repeat(11))).isTrue();
        assertThat(rule.matches("A".repeat(12))).isFalse();
        assertThat(rule.description()).isEqualTo("半角英数字と - _ の 8〜11 文字");

        CodeRule gaps = parse("10,8");
        assertThat(gaps.lengths()).containsExactly(8, 10);
        assertThat(gaps.matches("A".repeat(9))).isFalse();
        assertThat(gaps.maxLength()).isEqualTo(10);
        assertThat(gaps.description()).isEqualTo("半角英数字と - _ の 8・10 文字");
    }

    @Test
    void separatorsMayVary() {
        // カンマ・空白・セミコロン・読点・中黒・スラッシュ・縦線、全角、続けた区切り、前後の区切り、重なり
        List<Integer> expected = List.of(8, 9, 10, 11);
        for (String setting : List.of("8,9,10,11", "8 9 10 11", "8;9;10;11", "8、9、10、11", "8・9・10・11",
                "8/9/10/11", "8|9|10|11", "８，９，１０，１１", "8；　9；10；11", "8, 9 ,  10 ;11",
                " ,8,9,10,11, ", "8\t9\n10\r\n11", "11,10,9,8,8,08", "8･9･10･11")) {
            assertThat(parse(setting).lengths()).as(setting).isEqualTo(expected);
        }
    }

    @Test
    void all() {
        for (String setting : List.of("ALL", "all", " All ", "ＡＬＬ", "すべて")) {
            CodeRule rule = parse(setting);
            assertThat(rule.lengths()).as(setting).hasSize(30);
            assertThat(rule.matches("A")).isTrue();
            assertThat(rule.matches("A".repeat(30))).isTrue();
            assertThat(rule.matches("A".repeat(31))).isFalse();
            assertThat(rule.description()).isEqualTo("半角英数字と - _ の 30 文字以内");
        }
    }

    @Test
    void invalidSettings() {
        // 範囲（"8-11"）、範囲の外の数、数でないもの、空は、正しくない設定
        for (String setting : new String[] { null, "", "  ", ",", "0", "31", "8,31", "8-11", "8〜11", "8.5",
                "abc", "8,a", "ALL,8", "1000" }) {
            assertThat(CodeRule.parse(setting)).as(String.valueOf(setting)).isEmpty();
        }
        CodeRule invalid = CodeRule.invalid();
        assertThat(invalid.valid()).isFalse();
        assertThat(invalid.matches("A")).isFalse();
        assertThat(invalid.maxLength()).isEqualTo(30);
        assertThat(invalid.description()).contains("設定が正しくありません");
        assertThat(invalid.example(1)).isEqualTo("SAMPLE001");
    }

    @Test
    void examplesMatchTheRule() {
        // CSV のテンプレートファイルの見本のコード
        assertThat(parse("9").example(1)).isEqualTo("SAMPLE001");
        assertThat(parse("8,9,10,11").example(2)).isEqualTo("SAMPLE002");
        assertThat(parse("12").example(3)).isEqualTo("SAMPLE000003");
        assertThat(parse("1,2,3,4,5").example(1)).isEqualTo("SA001");
        assertThat(parse("2").example(3)).isEqualTo("03");
        assertThat(parse("1").example(3)).isEqualTo("3");
        assertThat(parse("8,10").example(1)).isEqualTo("SAMPL001");
        assertThat(parse("ALL").example(1)).isEqualTo("SAMPLE001");
        for (int length = 1; length <= 30; length++) {
            for (String setting : new String[] { String.valueOf(length), length + ",30", "1," + length }) {
                CodeRule rule = parse(setting);
                for (int no = 1; no <= 3; no++) {
                    assertThat(rule.matches(rule.example(no))).as("%s %d", setting, no).isTrue();
                }
            }
        }
    }
}
