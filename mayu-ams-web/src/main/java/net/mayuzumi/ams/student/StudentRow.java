package net.mayuzumi.ams.student;

import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 学生（{@code t_students} の 1 行）。年度と属性は {@link StudentYear}（年度ごと）に持つ。
 *
 * @param studentCode    学籍番号（使える文字数はテナントごとの {@code CodeRule}、{@code t_tenants.student_code_lengths}）
 * @param familyName     姓
 * @param givenName      名（ミドルネームのある人は、ミドルネームと名を半角の空白でつないだもの）
 * @param familyNameKana 姓のフリガナ（なければ {@code null}。使える文字は制限しない）
 * @param givenNameKana  名のフリガナ（なければ {@code null}）
 * @param note           備考（改行を使える。なければ {@code null}。一覧では読まないので {@code null}）
 */
public record StudentRow(String studentCode, String familyName, String givenName, String familyNameKana,
        String givenNameKana, String note) {

    /**
     * 氏名を返す。
     *
     * @return 姓・名を空白でつないだもの（ないものは飛ばす）
     */
    public String fullName() {
        return join(familyName, givenName);
    }

    /**
     * 氏名のフリガナを返す。
     *
     * @return 姓・名のフリガナを空白でつないだもの（ないものは飛ばす。どちらもなければ空文字）
     */
    public String fullNameKana() {
        return join(familyNameKana, givenNameKana);
    }

    private static String join(String family, String given) {
        return Stream.of(family, given)
                .filter(Objects::nonNull)
                .collect(Collectors.joining(" "));
    }
}
