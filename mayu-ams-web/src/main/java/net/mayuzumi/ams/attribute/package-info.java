/**
 * 学生・講義の属性（{@code attr_01}〜{@code attr_10}）と属性の木、属性の設定の画面（{@code /settings/attributes}）。
 *
 * <p>属性の意味はテナントごとに {@code t_attribute_definitions} で決め、属性の数や意味をコードに書かない
 * （画面の欄・CSV の列・SQL の列は、定義から作る）。選択肢は {@code t_attribute_values} で、{@code value_set_no} でつなぐ
 * （外部キーではなく {@link net.mayuzumi.ams.attribute.AttributeCatalog} でつなぐ）。
 *
 * <p>属性の木（{@code t_attribute_nodes}）の {@code node_code} は、選択肢コードを "-" でつないだ経路（例：G-GITC-GITCC2）。
 * そのため、選択肢コードは英数字だけにする。講義と学生の属性が合うかの比べ方は {@link net.mayuzumi.ams.attribute.AttributeMatch}。
 */
package net.mayuzumi.ams.attribute;
