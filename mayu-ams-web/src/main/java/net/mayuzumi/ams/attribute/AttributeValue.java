package net.mayuzumi.ams.attribute;

/**
 * 属性の選択肢（{@code t_attribute_values} の 1 行）。
 *
 * <p>画面に出す名前は、必ず {@code valueName} から出す（プログラムに名前を書かない）。
 *
 * @param valueCode  選択肢コード（半角英数字だけ。属性の木の経路では "-" でつなぐ。例：FY2026、GITC）
 * @param valueSetNo 選択肢の属性番号（{@code value_set_no}。どの属性の選択肢か。学生と講義で属性番号が違っても同じ選択肢を使える）
 * @param valueName  画面に出す名前（例：2026年度、ITカレッジ）
 */
public record AttributeValue(String valueCode, int valueSetNo, String valueName) {
}
