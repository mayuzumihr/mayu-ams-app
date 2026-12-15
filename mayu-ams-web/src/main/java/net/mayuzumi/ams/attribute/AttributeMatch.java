package net.mayuzumi.ams.attribute;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 講義の属性と学生の属性が合うかの比べ方。
 *
 * <p>履修者の追加（合わない学生は追加しない）と、属性の合わない履修の注意（講義・学生の詳細）で、同じ比べ方を使う。
 * 選択肢の属性番号（{@code value_set_no}）が同じ属性どうしを比べ、学生の属性のうち講義と同じ年度（{@code fiscal_year}）の 1 行で、
 * すべてそろえば合う。組み合わせは属性の定義から作り、コードに属性の番号を書かない（NEEC は 1 年度・3 学校・4 カレッジ・5 学科）。
 *
 * <p>講義の属性が空の列は比べない。学生の属性が空の列や、講義の年度の属性の行がない学生は合わない
 * （履修 {@code t_enrollments} は、外部キーで講義と同じ年度の学生の属性の行を指す。年度を管理しないテナントはどちらも 0）。
 */
public final class AttributeMatch {

    private static final Pattern ATTR_COLUMN = Pattern.compile("attr_(0[1-9]|10)");

    private AttributeMatch() {
    }

    /**
     * 比べる列の組。
     *
     * @param lectureColumn 講義の属性の列（{@code attr_01}〜{@code attr_10}）
     * @param studentColumn 選択肢の属性番号が同じ、学生の属性の列（{@code attr_01}〜{@code attr_10}）
     */
    public record Column(String lectureColumn, String studentColumn) {
    }

    /**
     * 講義の属性と学生の属性で、選択肢の属性番号（{@code value_set_no}）が同じものの組を作る。
     *
     * @param lectureDefinitions 講義の属性の定義（表示順）
     * @param studentDefinitions 学生の属性の定義
     * @return 比べる列の組（講義の表示順）。共通の {@code value_set_no} がなければ空（呼ぶ側は、だれも追加しない・注意を出さない）
     */
    public static List<Column> columns(List<AttributeDefinition> lectureDefinitions,
            List<AttributeDefinition> studentDefinitions) {
        List<Column> columns = new ArrayList<>();
        for (AttributeDefinition lecture : lectureDefinitions) {
            // 定義の一意キー（tenant_code, target_type, value_set_no）があるので、同じ番号の学生の属性は 1 つまで
            studentDefinitions.stream()
                    .filter(student -> student.valueSetNo() == lecture.valueSetNo())
                    .findFirst()
                    .ifPresent(student -> columns.add(new Column(lecture.column(), student.column())));
        }
        return columns;
    }

    /**
     * 属性が合う条件を、SQL の部品にする。
     *
     * <p>講義の属性の表の別名は {@code la}、学生の属性の表の別名は {@code sa}
     * （例：{@code " AND (la.attr_03 IS NULL OR sa.attr_02 = la.attr_03)"}）。部品は空白で始める。
     * 列名は {@link AttributeDefinition#column()} の {@code attr_01}〜{@code attr_10} だけで、念のため形を確かめてから埋め込む。
     *
     * @param columns 比べる列の組（{@link #columns(List, List)}）
     * @return SQL の条件（{@code AND} で始まる部品をつなげたもの）。組がなければ空文字
     * @throws IllegalArgumentException 列名の形が正しくないとき
     */
    public static String conditions(List<Column> columns) {
        StringBuilder conditions = new StringBuilder();
        for (Column column : columns) {
            if (!ATTR_COLUMN.matcher(column.lectureColumn()).matches()
                    || !ATTR_COLUMN.matcher(column.studentColumn()).matches()) {
                throw new IllegalArgumentException("属性の列名が不正です: " + column);
            }
            conditions.append(" AND (la.").append(column.lectureColumn()).append(" IS NULL OR sa.")
                    .append(column.studentColumn()).append(" = la.").append(column.lectureColumn()).append(")");
        }
        return conditions.toString();
    }

    /**
     * 履修のうち、学生の今の属性が講義の属性と合わないものだけにする、SQL の条件を作る。
     *
     * <p>履修の表の別名は {@code e} で、講義の属性を別名 {@code la} で LEFT JOIN しておく。
     * 履修と同じ年度の学生の属性の行が、{@link #conditions(List)} の条件に合わなければ「合わない」とする。
     *
     * @param columns 比べる列の組
     * @return {@code AND NOT EXISTS (…)} の形の SQL の部品（空白で始める）
     * @throws IllegalArgumentException 列名の形が正しくないとき
     */
    public static String notMatchedEnrollment(List<Column> columns) {
        return """
                 AND NOT EXISTS (SELECT 1
                                   FROM t_student_attributes sa
                                  WHERE sa.tenant_code = e.tenant_code AND sa.student_code = e.student_code
                                    AND sa.fiscal_year = e.fiscal_year
                """ + conditions(columns) + " )";
    }
}
