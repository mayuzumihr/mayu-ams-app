package net.mayuzumi.ams.attribute;

import java.util.Arrays;
import java.util.Optional;

/**
 * 属性の対象の種類（{@code t_attribute_definitions.target_type}）。
 *
 * <p>DB では確認制約 {@code chk_attribute_definitions_target} で値を決める（システム全体で共通）。
 * 値（STUDENT・LECTURE）、画面の名前、属性の値を持つ表は、ここにだけ書く（値が DB と同じことは {@code AttributeTargetTest} で確かめる）。
 * 並びは属性の設定画面の順（講義・学生）。
 */
public enum AttributeTarget {

    /** 講義（属性の値は {@code t_lecture_attributes}）。 */
    LECTURE("講義", "t_lecture_attributes"),
    /** 学生（属性の値は {@code t_student_attributes}、年度ごとに 1 行）。 */
    STUDENT("学生", "t_student_attributes");

    private final String label;
    private final String attributeTable;

    AttributeTarget(String label, String attributeTable) {
        this.label = label;
        this.attributeTable = attributeTable;
    }

    /**
     * DB の値を返す。
     *
     * @return {@code target_type} の値（定数の名前と同じ）
     */
    public String code() {
        return name();
    }

    /**
     * 画面に出す名前を返す。
     *
     * @return 例：学生
     */
    public String label() {
        return label;
    }

    /**
     * 属性の値を持つ表の名前を返す。SQL に表名を埋め込むので、ここで決めた名前だけを使う。
     *
     * @return 表の名前
     */
    String attributeTable() {
        return attributeTable;
    }

    /**
     * DB や画面から来た {@code target_type} の値から探す。
     *
     * @param code {@code target_type} の値（大文字・小文字を区別する）
     * @return 対象の種類。なければ空
     */
    public static Optional<AttributeTarget> fromCode(String code) {
        return Arrays.stream(values()).filter(t -> t.code().equals(code)).findFirst();
    }
}
