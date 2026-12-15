package net.mayuzumi.ams.web;

import java.io.IOException;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * CSV の読み書き。
 *
 * <p>形は RFC 4180 に合わせる。区切りはカンマで、" で囲んだ欄の中ではカンマ・改行も使え、"" は " 1 文字になる。
 * 読むときは UTF-8 か Shift_JIS（{@link #decode(byte[])}）、書くときは UTF-8 で、Excel で開けるように先頭に BOM を付ける
 * （{@link #writeBom(Writer)}）。アップロードの流れは {@link CsvUpload}。
 */
public final class Csv {

    private static final char BOM = '﻿';
    // Excel の「CSV（コンマ区切り）」は Shift_JIS（Windows の文字）で保存する
    private static final Charset SHIFT_JIS = Charset.forName("Windows-31J");

    private Csv() {
    }

    /**
     * CSV を読んだ結果。
     *
     * @param records 行（レコード）ごとの欄のリスト。すべての欄が空の行は含まない。{@code error} があれば空
     * @param lineNos {@code records} の各行の、表計算ソフトで開いたときの行番号（1 から）。飛ばした空の行も数え、
     *                " で囲んだ欄の中の改行は数えない
     * @param error   読めなかった理由（" の閉じ忘れなど）。読めたときは空
     */
    public record Parsed(List<List<String>> records, List<Integer> lineNos, Optional<String> error) {
    }

    /**
     * ファイルの中身（バイト）を文字にする。
     *
     * <p>まず UTF-8 として読み（先頭の BOM はあってもなくてもよく、あれば除く）、読めなければ Shift_JIS（Windows-31J。
     * Excel の「CSV（コンマ区切り）」で保存した形）で読む。どちらも、正しくない並びのバイトがあれば読めないとみなす。
     *
     * @param bytes ファイルの中身
     * @return 読んだ文字。どちらの文字コードでも読めなければ空
     */
    public static Optional<String> decode(byte[] bytes) {
        for (Charset charset : List.of(StandardCharsets.UTF_8, SHIFT_JIS)) {
            try {
                String text = charset.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes))
                        .toString();
                return Optional.of(!text.isEmpty() && text.charAt(0) == BOM ? text.substring(1) : text);
            } catch (CharacterCodingException e) {
                // 次の文字コードで読む
            }
        }
        return Optional.empty();
    }

    /**
     * CSV の文字を、行（レコード）ごとの欄のリストにする。
     *
     * <p>改行は CRLF・LF・CR のどれでもよい。すべての欄が空の行（Excel で中身を消した行など）は飛ばす。
     * 先頭の BOM は読まない。欄の値の前後の空白はそのまま残す（整えるのは使う側）。
     * 各行の行番号も返す（空の行を飛ばしても、エラーの「3 行目：…」が表計算ソフトの行と合うように）。
     *
     * @param csv CSV の文字
     * @return 読んだ結果。" で始めた欄が閉じられていなければ、エラーにして行は返さない
     */
    public static Parsed parse(String csv) {
        // 先頭の BOM は読まない（decode で除いたあとの文字でも、除く前の文字でもよい）
        String text = !csv.isEmpty() && csv.charAt(0) == BOM ? csv.substring(1) : csv;
        List<List<String>> records = new ArrayList<>();
        List<Integer> lineNos = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        // 今の行（レコード）の番号。表計算ソフトの行と同じく、飛ばす空の行も数え、" で囲んだ欄の中の改行は数えない
        int line = 1;
        int quoteLine = 1;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    field.append('"');
                    i += 2;
                    continue;
                }
                if (c == '"') {
                    quoted = false;
                } else {
                    field.append(c);
                }
                i++;
                continue;
            }
            if (c == '"' && field.isEmpty()) {
                quoted = true;
                quoteLine = line;
            } else if (c == ',') {
                fields.add(field.toString());
                field.setLength(0);
            } else if (c == '\r' || c == '\n') {
                fields.add(field.toString());
                field.setLength(0);
                addRecord(records, lineNos, fields, line);
                fields = new ArrayList<>();
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                line++;
            } else {
                field.append(c);
            }
            i++;
        }
        if (quoted) {
            return new Parsed(List.of(), List.of(), Optional.of(quoteLine + " 行目の \" で始めた欄が \" で閉じられていません。"));
        }
        fields.add(field.toString());
        addRecord(records, lineNos, fields, line);
        return new Parsed(records, lineNos, Optional.empty());
    }

    // すべての欄が空なら足さない
    private static void addRecord(List<List<String>> records, List<Integer> lineNos, List<String> fields, int lineNo) {
        if (fields.stream().anyMatch(f -> !f.isBlank())) {
            records.add(List.copyOf(fields));
            lineNos.add(lineNo);
        }
    }

    /**
     * CSV の先頭に BOM を書く（Excel が UTF-8 と分かるように）。
     *
     * @param out 書き込み先（UTF-8 で書くもの）
     * @throws IOException 書き込めなかったとき
     */
    public static void writeBom(Writer out) throws IOException {
        out.write(BOM);
    }

    /**
     * CSV の 1 行を書く。
     *
     * <p>各欄は {@link #field(String)} の形にし、カンマで区切る。行の終わりの改行は CRLF。
     *
     * @param out    書き込み先
     * @param values 欄の値（{@code null} は入れない）
     * @throws IOException 書き込めなかったとき
     */
    public static void writeLine(Writer out, List<String> values) throws IOException {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                out.write(',');
            }
            out.write(field(values.get(i)));
        }
        out.write("\r\n");
    }

    /**
     * 値を CSV の 1 つの欄の形にする。
     *
     * <p>表計算ソフトで式として読まれないように（CSV インジェクションを防ぐため）、= + - @ とタブ・CR で始まる値は、
     * 先頭に ' を付ける。そのうえで、カンマ・ダブルクォート・改行があれば " で囲み、中の " は "" にする。
     *
     * @param value 欄の値（{@code null} は入れない）
     * @return CSV に書く形の文字
     */
    public static String field(String value) {
        String text = value;
        if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
            text = "'" + text;
        }
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            text = "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }
}
