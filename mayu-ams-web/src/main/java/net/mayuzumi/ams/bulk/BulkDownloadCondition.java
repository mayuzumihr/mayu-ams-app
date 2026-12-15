package net.mayuzumi.ams.bulk;

import java.time.LocalDate;
import java.util.Map;

/**
 * 出席の一括ダウンロードの条件（【講義ごと】【学生ごと】で共通。項目の名前は時限出席リストの条件 {@code RateCondition} とそろえている）。
 *
 * <p>【講義ごと】は出席率リストの講義別〈③④〉、【学生ごと】は学生別〈①②〉と同じ欄。
 *
 * @param keyword      キーワード（講義ごとは講義コード・講義名、学生ごとは学籍番号・氏名・フリガナ。なければ空）
 * @param attrValues   属性の条件（講義ごとは講義、学生ごとは学生の属性。列名 {@code attr_01} など → 選択肢コード）
 * @param dateFrom     期間の開始日（実施日。なければ {@code null}）
 * @param dateTo       期間の終了日（なければ {@code null}）
 * @param viewerUserId 担当の講義だけにするユーザー（講義ごとは担当の講義に、学生ごとは担当の講義の履修者の、その講義の出席に絞る。
 *                     すべての講義を見られる立場は {@code null}）
 */
record BulkDownloadCondition(String keyword, Map<String, String> attrValues, LocalDate dateFrom, LocalDate dateTo,
        String viewerUserId) {
}
