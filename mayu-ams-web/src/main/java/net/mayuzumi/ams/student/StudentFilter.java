package net.mayuzumi.ams.student;

import java.util.Map;

/**
 * 学生一覧の絞り込みの条件。
 *
 * @param keyword      キーワード（学籍番号・氏名・フリガナで探す。なければ {@code null}）
 * @param viewerUserId {@code null} ならテナントのすべての学生。そうでなければ、このユーザーが担当する講義の履修者だけ（一般教員）
 * @param attrValues   列名（{@code attr_01}〜{@code attr_10}）→ 選んだ選択肢コード。
 *                     同じ年度の学生の属性（{@code t_student_attributes} の 1 行）でそろうものだけを出す
 */
record StudentFilter(String keyword, String viewerUserId, Map<String, String> attrValues) {
}
