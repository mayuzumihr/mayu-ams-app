package net.mayuzumi.ams.lecture;

import java.util.List;

/**
 * 講義の 1 行（年度・属性と担当者の名前を含む）。
 *
 * @param lectureCode     講義コード（1 つのコードが 1 回の開講。使える文字数はテナントごとの {@code CodeRule}、{@code t_tenants.lecture_code_lengths}）
 * @param lectureName     講義名
 * @param fiscalYear      講義の年度（{@code t_lecture_attributes.fiscal_year}。講義の属性の行がなければ {@code null}）
 * @param attrs           {@code attr_01}〜{@code attr_10} の選択肢コード（使わない属性は {@code null}）
 * @param instructorNames 講義担当の名前（画面に出す形。いなければ {@code null}）
 */
public record LectureRow(String lectureCode, String lectureName, Integer fiscalYear,
        List<String> attrs, String instructorNames) {

    /**
     * 属性の選択肢コードを返す。
     *
     * @param attrNo 属性番号（1〜10）
     * @return 選択肢コード（値がなければ {@code null}）
     */
    public String attr(int attrNo) {
        return attrs.get(attrNo - 1);
    }
}
