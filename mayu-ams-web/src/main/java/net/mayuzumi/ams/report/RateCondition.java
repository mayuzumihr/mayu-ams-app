package net.mayuzumi.ams.report;

import java.time.LocalDate;
import java.util.Map;

/**
 * 出席率のリストの条件。
 *
 * @param keyword      キーワード（学生系は学籍番号・氏名・フリガナ、講義系は講義コード・講義名で探す。なければ {@code null}）
 * @param attrValues   列名（{@code attr_01}〜{@code attr_10}）→ 選んだ選択肢コード。学生系は学生の属性、講義系は講義の属性
 * @param dateFrom     数える時限の実施日の範囲の始め（{@code null} なら始めを決めない）
 * @param dateTo       数える時限の実施日の範囲の終わり（{@code null} なら終わりを決めない。どちらも {@code null} なら全期間）
 * @param viewerUserId {@code null} ならテナントのすべての講義・学生。そうでなければ、このユーザーが担当する講義の分だけ（一般教員）
 */
record RateCondition(String keyword, Map<String, String> attrValues, LocalDate dateFrom, LocalDate dateTo,
        String viewerUserId) {
}
