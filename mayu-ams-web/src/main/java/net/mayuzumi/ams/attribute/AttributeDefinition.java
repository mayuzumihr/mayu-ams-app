package net.mayuzumi.ams.attribute;

/**
 * 属性の定義（{@code t_attribute_definitions} の 1 行）。
 *
 * <p>学生・講義の属性の列（{@code attr_01}〜{@code attr_10}）の意味を、テナントごとに決める。
 * 属性の数や意味はコードに書かず、この定義から画面の欄・CSV の列・SQL の列を作る。
 *
 * @param attrNo     属性番号（1〜10。列 {@code attr_01}〜{@code attr_10} の番号）
 * @param attrName   属性の名前（例：学校）
 * @param valueSetNo 選択肢の属性番号（{@code t_attribute_values.value_set_no}。外部キーではなく {@link AttributeCatalog} でつなぐ）
 */
public record AttributeDefinition(int attrNo, String attrName, int valueSetNo) {

    /**
     * 定義を作る。
     *
     * @param attrNo     属性番号
     * @param attrName   属性の名前
     * @param valueSetNo 選択肢の属性番号
     * @throws IllegalArgumentException 属性番号が 1〜10 でないとき（列名を作れないため）
     */
    public AttributeDefinition {
        if (attrNo < 1 || attrNo > 10) {
            throw new IllegalArgumentException("属性番号は 1〜10: " + attrNo);
        }
    }

    /**
     * 属性の値を持つ表（{@code t_lecture_attributes}・{@code t_student_attributes}）の列名を返す。
     *
     * @return {@code attr_01}〜{@code attr_10}（SQL に埋め込むので、この形だけを返す）
     */
    public String column() {
        return "attr_%02d".formatted(attrNo);
    }
}
