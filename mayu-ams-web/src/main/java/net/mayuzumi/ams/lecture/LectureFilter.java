package net.mayuzumi.ams.lecture;

import java.util.Map;

/**
 * 講義一覧の絞り込みの条件。
 *
 * @param keyword      キーワード（講義コード・講義名で探す。なければ {@code null}）
 * @param viewerUserId 一般教員のユーザー ID。その教員が担当する講義だけを見せる。
 *                     {@code null} ならテナント全体（担当以外の講義を扱える立場：管理者・事務職員・管理職教員）
 * @param attrValues   列名（{@code attr_01}〜{@code attr_10}）→ 選んだ選択肢コード（講義の属性）
 */
record LectureFilter(String keyword, String viewerUserId, Map<String, String> attrValues) {
}
