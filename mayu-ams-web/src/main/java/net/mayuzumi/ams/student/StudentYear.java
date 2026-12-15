package net.mayuzumi.ams.student;

import java.util.List;

/**
 * 学生のある年度の属性（{@code t_student_attributes} の 1 行）。
 *
 * @param fiscalYear 年度（年度を管理しないテナントは 0）
 * @param attrs      {@code attr_01}〜{@code attr_10} の選択肢コード（使わない属性は {@code null}）
 */
public record StudentYear(int fiscalYear, List<String> attrs) {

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
