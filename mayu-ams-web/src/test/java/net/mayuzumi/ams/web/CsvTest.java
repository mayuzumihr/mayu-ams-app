package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

class CsvTest {

    // 行の数の上限（application.yaml の ams.csv.upload.lectures.max-rows など〈講義・学生・ユーザー〉と同じ値で確かめる）
    private static final int MAX_ROWS = 1000;

    @Test
    void parsesQuotedFieldsAndLineBreaks() {
        Csv.Parsed parsed = Csv.parse("a,b,c\r\n\"x,1\",\"say \"\"hi\"\"\",\"2\n行\"\n,,\n\nlast,,");
        assertThat(parsed.error()).isEmpty();
        // すべての欄が空の行と空行は飛ばす。最後の行は改行がなくても読む
        assertThat(parsed.records()).containsExactly(
                List.of("a", "b", "c"),
                List.of("x,1", "say \"hi\"", "2\n行"),
                List.of("last", "", ""));
    }

    @Test
    void unclosedQuoteIsAnError() {
        assertThat(Csv.parse("a,\"b\nc").error()).hasValueSatisfying(e -> assertThat(e).contains("閉じられていません"));
        // どの行で始めた欄かも出す
        assertThat(Csv.parse("a,b\r\nc,d\r\n\r\ne,\"f\ng").error()).hasValue("4 行目の \" で始めた欄が \" で閉じられていません。");
    }

    @Test
    void lineNumbersMatchSpreadsheetRows() {
        // 飛ばした空の行・カンマだけの行も数え、" で囲んだ欄の中の改行（CRLF・LF・CR）は数えない（表計算ソフトの行と同じ）
        Csv.Parsed parsed = Csv.parse("h1,h2\r\n\"x\r\ny\",1\r\n\r\n,\n\"p\nq\rr\",2\rlast,3");
        assertThat(parsed.records()).containsExactly(
                List.of("h1", "h2"), List.of("x\r\ny", "1"), List.of("p\nq\rr", "2"), List.of("last", "3"));
        assertThat(parsed.lineNos()).containsExactly(1, 2, 5, 6);
    }

    @Test
    void decodesUtf8WithOrWithoutBomAndShiftJis() {
        assertThat(Csv.decode("﻿講義,a".getBytes(StandardCharsets.UTF_8))).hasValue("講義,a");
        assertThat(Csv.decode("講義,a".getBytes(StandardCharsets.UTF_8))).hasValue("講義,a");
        // Excel の「CSV（コンマ区切り）」の形
        assertThat(Csv.decode("講義,ｱ,①".getBytes(Charset.forName("Windows-31J")))).hasValue("講義,ｱ,①");
        // どちらでも読めないもの
        assertThat(Csv.decode(new byte[] { (byte) 0x82, (byte) 0xFF })).isEmpty();
    }

    @Test
    void fieldsAreQuotedAndFormulasEscaped() {
        assertThat(Csv.field("a,b")).isEqualTo("\"a,b\"");
        assertThat(Csv.field("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
        assertThat(Csv.field("=1+1")).isEqualTo("'=1+1");
        assertThat(Csv.field("")).isEmpty();
    }

    @Test
    void readChecksHeaderRowCountAndColumns() {
        List<String> header = List.of("コード", "名前");
        assertThat(CsvUpload.read("コード,名前\nA,あ\nB\n", header, MAX_ROWS).rows())
                .extracting(CsvUpload.Row::lineNo, CsvUpload.Row::values)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(2, List.of("A", "あ")),
                        org.assertj.core.groups.Tuple.tuple(3, List.of("B", "")));
        // 見出しの前後の空白は許す
        assertThat(CsvUpload.read(" コード , 名前 \nA,あ", header, MAX_ROWS).errors()).isEmpty();
        assertThat(CsvUpload.read("名前,コード\nA,あ", header, MAX_ROWS).errors().getFirst()).contains("1 行目の見出し");
        assertThat(CsvUpload.read("コード,名前\n", header, MAX_ROWS).errors().getFirst()).contains("登録するデータがありません");
        assertThat(CsvUpload.read("コード,名前\nA,あ,い\n", header, MAX_ROWS).errors())
                .containsExactly("2 行目：列が 3 個あります（見出しは 2 個）。カンマを含む値は \" で囲んでください。");
        String many = "コード,名前\n" + "A,あ\n".repeat(MAX_ROWS + 1);
        assertThat(CsvUpload.read(many, header, MAX_ROWS).errors().getFirst()).contains("1000 行までです（1001 行ありました）");
        assertThat(CsvUpload.read("コード,名前\n" + "A,あ\n".repeat(MAX_ROWS), header, MAX_ROWS).rows())
                .hasSize(MAX_ROWS);
    }

    @Test
    void codesAreHalfWidth() {
        assertThat(CsvUpload.code(" Ｌ０１　")).isEqualTo("L01");
    }
}
