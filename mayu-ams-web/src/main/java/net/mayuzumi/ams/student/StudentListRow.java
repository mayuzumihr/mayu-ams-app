package net.mayuzumi.ams.student;

import java.util.List;

/**
 * 学生一覧の 1 行。
 *
 * @param student    学生
 * @param fiscalYear {@code attrs} の年度（{@code t_student_attributes.fiscal_year}）。属性の行がなければ {@code null}
 * @param attrs   条件に合う年度のうちいちばん新しい年度の学生の属性（{@code attr_01}〜{@code attr_10} の選択肢コード）。
 *                条件がなければいちばん新しい年度の属性。属性の行がなければすべて {@code null}
 */
public record StudentListRow(StudentRow student, Integer fiscalYear, List<String> attrs) {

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
