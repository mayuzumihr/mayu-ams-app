package net.mayuzumi.ams.user;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import net.mayuzumi.ams.tenant.Role;

/**
 * ユーザー（{@code t_users} の 1 行と、その立場）。
 *
 * @param userId         ユーザー ID（半角英数字と "."・"-"・"_"。大文字・小文字を区別しない。既存のユーザーはメールアドレスの @ の前）
 * @param role           立場
 * @param familyName     姓（姓と名に分けられない人は名称）
 * @param givenName      名（姓と名に分けられない人は「.」。ミドルネームのある人は、ミドルネームと名を半角の空白でつないだもの）
 * @param familyNameKana 姓のフリガナ（なければ {@code null}。使える文字は制限しない）
 * @param givenNameKana  名のフリガナ（なければ {@code null}）
 * @param shortName      略称（画面のヘッダーに出す名前。なければ {@code null}）
 * @param email          連絡用のメールアドレス（なければ {@code null}。ID サービスの照合の値とは別に持つ）
 * @param lastAccessedAt 最終アクセス日時（日本時間。画面に出すだけで、ここからは書き込まない）
 */
public record UserRow(String userId, Role role, String familyName, String givenName, String familyNameKana,
        String givenNameKana, String shortName, String email, LocalDateTime lastAccessedAt) {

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
