package net.mayuzumi.ams.attribute;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.stereotype.Repository;

import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;

/**
 * 属性の定義（{@code t_attribute_definitions}）・選択肢（{@code t_attribute_values}）・属性の木（{@code t_attribute_nodes}）を読む。
 *
 * <p>講義・学生・リスト・CSV の画面で、属性の欄や絞り込みを作るのに使う（設定の画面の読み書きは {@link AttributeSettingRepository}）。
 * テナントのデータはキャッシュしないので、リクエストのたびに読む。
 */
@Repository
public class AttributeRepository {

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    public AttributeRepository(TenantJdbc db) {
        this.db = db;
    }

    /**
     * 対象（学生・講義）の属性の定義と、その選択肢、属性の木を読む。
     *
     * @param tenant ログインしている人のテナント
     * @param target 対象（学生か講義）
     * @return 属性の定義・選択肢・木をまとめたもの
     */
    public AttributeCatalog findCatalog(TenantContext tenant, AttributeTarget target) {
        List<AttributeDefinition> definitions = findDefinitions(tenant, target);
        List<AttributeValue> values = db.sql(tenant, """
                SELECT value_code, value_set_no, value_name
                  FROM t_attribute_values
                 WHERE tenant_code = :tenant
                 ORDER BY value_set_no, display_order, value_code
                """)
                .query(AttributeValue.class)
                .list();
        // 値ごとの親ノード（同じ値が、いくつもの親の下にある。例：ＩＴカレッジは八王子にも蒲田にもある）
        Map<String, List<String>> parentsByValue = new HashMap<>();
        db.sql(tenant, """
                SELECT value_code, COALESCE(parent_node_code, '') AS parent_node_code
                  FROM t_attribute_nodes
                 WHERE tenant_code = :tenant
                 ORDER BY value_code, parent_node_code
                """)
                .query((rs, rowNum) -> parentsByValue
                        .computeIfAbsent(rs.getString("value_code"), k -> new ArrayList<>())
                        .add(rs.getString("parent_node_code")))
                .list();
        return new AttributeCatalog(definitions, values, findTreeAttrNos(tenant, target), parentsByValue);
    }

    /**
     * 対象（学生・講義）の属性の定義だけを読む。
     *
     * @param tenant ログインしている人のテナント
     * @param target 対象（学生か講義）
     * @return 属性の定義（表示順、同じなら属性番号の順）
     */
    public List<AttributeDefinition> findDefinitions(TenantContext tenant, AttributeTarget target) {
        return db.sql(tenant, """
                SELECT attr_no, attr_name, value_set_no
                  FROM t_attribute_definitions
                 WHERE tenant_code = :tenant AND target_type = :targetType
                 ORDER BY display_order, attr_no
                """)
                .param("targetType", target.code())
                .query(AttributeDefinition.class)
                .list();
    }

    /**
     * 入力された属性の値を確かめる（{@link AttributeCatalog#validate(Map)}）。
     *
     * @param tenant ログインしている人のテナント
     * @param target 対象（学生か講義）
     * @param values 属性番号 → 選択肢コード（選ばなかった属性は入れない）
     * @return 問題がなければ空、あれば画面に出す理由
     */
    public Optional<String> validate(TenantContext tenant, AttributeTarget target, Map<Integer, String> values) {
        return findCatalog(tenant, target).validate(values);
    }

    /**
     * 詳細の画面での変更を確かめる。今の値から変えていない属性は確かめない（{@link AttributeCatalog#validate(Map, Map)}）。
     *
     * @param tenant  ログインしている人のテナント
     * @param target  対象（学生か講義）
     * @param values  属性番号 → 選択肢コード（変えたあとの値）
     * @param current 属性番号 → 選択肢コード（今の値）
     * @return 問題がなければ空、あれば画面に出す理由
     */
    public Optional<String> validate(TenantContext tenant, AttributeTarget target, Map<Integer, String> values,
            Map<Integer, String> current) {
        return findCatalog(tenant, target).validate(values, current);
    }

    /**
     * 属性の木（{@code t_attribute_nodes}）に使う属性番号を、木の上から順に読む（例：NEEC の講義は 3 学校、4 カレッジ、5 学科）。
     *
     * <p>木の各ノードの値の属性と、その親ノードの値の属性の組から決める（並びは {@link #treeOrder(Map)}）。
     *
     * @param tenant ログインしている人のテナント
     * @param target 対象（学生か講義）
     * @return 属性番号（木の上から順）。木を作っていなければ空
     */
    public List<Integer> findTreeAttrNos(TenantContext tenant, AttributeTarget target) {
        Map<Integer, Set<Integer>> parents = new HashMap<>();
        db.sql(tenant, """
                SELECT DISTINCT d.attr_no, pd.attr_no AS parent_attr_no
                  FROM t_attribute_nodes n
                  JOIN t_attribute_values v
                    ON v.tenant_code = n.tenant_code AND v.value_code = n.value_code
                  JOIN t_attribute_definitions d
                    ON d.tenant_code = v.tenant_code AND d.target_type = :targetType AND d.value_set_no = v.value_set_no
                  LEFT JOIN t_attribute_nodes pn
                    ON pn.tenant_code = n.tenant_code AND pn.node_code = n.parent_node_code
                  LEFT JOIN t_attribute_values pv
                    ON pv.tenant_code = pn.tenant_code AND pv.value_code = pn.value_code
                  LEFT JOIN t_attribute_definitions pd
                    ON pd.tenant_code = pv.tenant_code AND pd.target_type = :targetType AND pd.value_set_no = pv.value_set_no
                 WHERE n.tenant_code = :tenant
                """)
                .param("targetType", target.code())
                .query((rs, rowNum) -> {
                    Set<Integer> set = parents.computeIfAbsent(rs.getInt("attr_no"), k -> new HashSet<>());
                    Integer parent = rs.getObject("parent_attr_no", Integer.class);
                    if (parent != null) {
                        set.add(parent);
                    }
                    return null;
                })
                .list();
        return treeOrder(parents);
    }

    /**
     * 属性どうしの親の対応から、木の上から順の属性番号を作る。
     *
     * <p>途中の段がない場所もあるので、親は 1 つとは限らない（例：北海道では学科のすぐ上が学校）。
     * 上にある属性がすべて並んだものから、番号の小さい順に並べる。親子が輪になっている属性は入れない。
     *
     * @param parentsByAttrNo 属性番号 → 木でその上にある属性番号（最上位は空）
     * @return 属性番号（木の上から順）
     */
    static List<Integer> treeOrder(Map<Integer, Set<Integer>> parentsByAttrNo) {
        Map<Integer, Set<Integer>> rest = new TreeMap<>(parentsByAttrNo);
        List<Integer> order = new ArrayList<>();
        while (true) {
            Integer next = rest.entrySet().stream()
                    .filter(e -> order.containsAll(e.getValue()))
                    .map(Map.Entry::getKey)
                    .findFirst()
                    .orElse(null);
            if (next == null) {
                return List.copyOf(order);
            }
            order.add(next);
            rest.remove(next);
        }
    }
}
