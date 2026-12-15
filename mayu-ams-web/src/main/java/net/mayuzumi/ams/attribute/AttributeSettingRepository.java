package net.mayuzumi.ams.attribute;

import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;

/**
 * 属性の設定（定義・選択肢・属性の木）の読み書き。属性の設定の画面（{@link AttributeSettingController}）で使う。
 *
 * <p>講義・学生のデータで使っているものは、データと合わなくならないように、削除や意味の変更をしない
 * （値の入っている属性の削除と選択肢の属性番号の変更、使っている選択肢の削除、データが経路を使っているノードの削除）。
 * 講義・学生の画面で属性を読むのは {@link AttributeRepository}。
 */
@Repository
class AttributeSettingRepository {

    /** 追加・変更・削除の結果。 */
    enum Result {
        /** できた。 */
        DONE,
        /** 対象（定義・選択肢・ノード、またはノードの親や選択肢）がない。 */
        NOT_FOUND,
        /** 同じコード・番号がすでにある。 */
        DUPLICATE,
        /** データや属性の木で使っている。 */
        IN_USE,
        /** 同じ対象の別の属性が、同じ選択肢の属性番号を使っている。 */
        VALUES_TAKEN
    }

    /**
     * 属性の定義の 1 行（設定の画面で扱う形）。
     *
     * @param targetType   対象の種類（{@link AttributeTarget#code()}）
     * @param attrNo       属性番号（1〜10）
     * @param attrName     名前
     * @param displayOrder 表示順
     * @param valueSetNo   選択肢の属性番号
     * @param used         この属性に値が入っている講義・学生の属性の行の数（読むときだけ）
     */
    record DefinitionRow(String targetType, int attrNo, String attrName, int displayOrder, int valueSetNo,
            int used) {
    }

    /**
     * 選択肢の 1 行（設定の画面で扱う形）。
     *
     * @param valueCode    選択肢コード（半角英数字だけ）
     * @param valueSetNo   選択肢の属性番号
     * @param valueName    名前
     * @param displayOrder 表示順
     * @param used         講義・学生のデータと属性の木で使っている数（読むときだけ。0 でなければ削除できない）
     */
    record ValueRow(String valueCode, int valueSetNo, String valueName, int displayOrder, int used) {
    }

    /**
     * 属性の木のノード（{@code t_attribute_nodes} の 1 行と、画面に出す値）。
     *
     * @param nodeCode       ノードコード（選択肢コードを "-" でつないだ経路。例：G-GITC-GITCC2）
     * @param parentNodeCode 親のノードコード（最上位は {@code null}）
     * @param valueCode      このノードの選択肢コード
     * @param valueName      選択肢の名前
     * @param valueSetNo     選択肢の属性番号
     * @param displayOrder   表示順（兄弟の中での順）
     * @param depth          深さ（最上位が 0）
     * @param children       子の数（0 でなければ削除できない）
     * @param used           このノードの経路を属性に持つ講義・学生の属性の行の数（{@link #pathCounts}。0 でなければ削除できない）
     */
    record NodeRow(String nodeCode, String parentNodeCode, String valueCode, String valueName, int valueSetNo,
            int displayOrder, int depth, int children, int used) {
    }

    /** ノードの削除の結果。 */
    enum NodeRemoveResult {
        /** 削除した。 */
        REMOVED,
        /** そのノードがない。 */
        NOT_FOUND,
        /** 下にノードがある。 */
        HAS_CHILDREN,
        /** 講義・学生のデータがこのノードの経路を使っている。 */
        USED
    }

    /**
     * 木の経路ごとの、講義・学生の属性の行の数。
     *
     * @param target 対象（講義か学生）
     * @param path   経路（木の属性の値を、木の上から順に、値のないものを飛ばして "-" でつないだもの。
     *               {@link AttributeCatalog#validate(Map)} と同じ考え方で、ノードがあれば、そのノードコードと同じ）
     * @param names  経路の名前（例：「蒲田 → 情報処理科」）
     * @param rows   その経路の属性の行の数
     */
    record PathCount(AttributeTarget target, String path, String names, int rows) {
    }

    private static final List<String> ATTR_NAMES = IntStream.rangeClosed(1, 10)
            .mapToObj(i -> "attr_%02d".formatted(i))
            .toList();

    private final TenantJdbc db;
    private final AttributeRepository attributes;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db         DB の入口
     * @param attributes 属性を読むリポジトリ（木に使う属性番号を読む）
     */
    AttributeSettingRepository(TenantJdbc db, AttributeRepository attributes) {
        this.db = db;
        this.attributes = attributes;
    }

    // ---- 属性の定義

    /**
     * 属性の定義をすべて読む。値の入っている行の数も数える。
     *
     * @param tenant ログインしている人のテナント
     * @return 属性の定義（対象の種類ごと、表示順の順）
     */
    List<DefinitionRow> findDefinitions(TenantContext tenant) {
        List<DefinitionRow> rows = db.sql(tenant, """
                SELECT d.target_type, d.attr_no, d.attr_name, d.value_set_no, d.display_order, 0 AS used
                  FROM t_attribute_definitions d
                 WHERE d.tenant_code = :tenant
                 ORDER BY d.target_type, d.display_order, d.attr_no
                """)
                .query(DefinitionRow.class)
                .list();
        return rows.stream()
                .map(d -> new DefinitionRow(d.targetType(), d.attrNo(), d.attrName(), d.displayOrder(),
                        d.valueSetNo(), countUsage(tenant, d.targetType(), d.attrNo())))
                .toList();
    }

    /**
     * 属性の定義を 1 つ読む。
     *
     * <p>値の入っている行の数は数えない（{@code used} は 0）。使っているかは {@code isDefinitionUsed} で確かめる。
     *
     * @param tenant ログインしている人のテナント
     * @param targetType 対象の種類
     * @param attrNo     属性番号
     * @return 属性の定義。なければ空
     */
    Optional<DefinitionRow> findDefinition(TenantContext tenant, String targetType, int attrNo) {
        return db.sql(tenant, """
                SELECT d.target_type, d.attr_no, d.attr_name, d.value_set_no, d.display_order, 0 AS used
                  FROM t_attribute_definitions d
                 WHERE d.tenant_code = :tenant AND d.target_type = :targetType AND d.attr_no = :attrNo
                """)
                .param("targetType", targetType)
                .param("attrNo", attrNo)
                .query(DefinitionRow.class)
                .optional();
    }

    /**
     * 講義・学生のデータで、この属性に値が入っている行の数を数える。
     *
     * @param tenant ログインしている人のテナント
     * @param targetType 対象の種類（{@link AttributeTarget} にある値だけ）
     * @param attrNo     属性番号（1〜10）
     * @return 値が入っている属性の行の数
     * @throws IllegalArgumentException 対象の種類が {@link AttributeTarget} にないとき
     */
    int countUsage(TenantContext tenant, String targetType, int attrNo) {
        String table = table(targetType);
        String column = ATTR_NAMES.get(attrNo - 1);
        return db.sql(tenant, "SELECT COUNT(*) FROM " + table
                + " WHERE tenant_code = :tenant AND " + column + " IS NOT NULL")
                .query(Integer.class)
                .single();
    }

    /**
     * 講義・学生のデータで、この属性に値が入っている行があるかを判定する（削除・選択肢の属性番号の変更の前の確認）。
     *
     * <p>あるかどうかだけ分かればよいので、1 件見つかったところで止める（件数を出す画面は {@link #countUsage}）。
     */
    private boolean isDefinitionUsed(TenantContext tenant, String targetType, int attrNo) {
        String table = table(targetType);
        String column = ATTR_NAMES.get(attrNo - 1);
        return db.sql(tenant, "SELECT 1 FROM " + table
                + " WHERE tenant_code = :tenant AND " + column + " IS NOT NULL LIMIT 1")
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    /**
     * 同じ対象の別の属性が、この選択肢の属性番号を使っているかを判定する。
     *
     * <p>属性の木では選択肢の属性番号から属性を決めるので、同じ対象の中では重ならないようにする。
     *
     * @param tenant ログインしている人のテナント
     * @param targetType 対象の種類
     * @param attrNo     自分の属性番号（これは比べない）
     * @param valueSetNo 選択肢の属性番号
     * @return {@code attrNo} 以外の属性が使っていれば {@code true}
     */
    boolean isValueSetNoTaken(TenantContext tenant, String targetType, int attrNo, int valueSetNo) {
        return db.sql(tenant, """
                SELECT COUNT(*)
                  FROM t_attribute_definitions
                 WHERE tenant_code = :tenant AND target_type = :targetType AND value_set_no = :valueSetNo
                   AND attr_no <> :attrNo
                """)
                .param("targetType", targetType)
                .param("attrNo", attrNo)
                .param("valueSetNo", valueSetNo)
                .query(Integer.class)
                .single() > 0;
    }

    /**
     * 属性の定義を追加する。
     *
     * @param tenant ログインしている人のテナント
     * @param definition 追加する定義（{@code used} は使わない）
     * @return {@link Result#DONE}、同じ属性番号があれば {@link Result#DUPLICATE}、
     *         選択肢の属性番号を同じ対象の別の属性が使っていれば {@link Result#VALUES_TAKEN}
     */
    @Transactional
    Result insertDefinition(TenantContext tenant, DefinitionRow definition) {
        if (isValueSetNoTaken(tenant, definition.targetType(), definition.attrNo(), definition.valueSetNo())) {
            return Result.VALUES_TAKEN;
        }
        try {
            db.sql(tenant, """
                    INSERT INTO t_attribute_definitions
                      (tenant_code, target_type, attr_no, attr_name, value_set_no, display_order)
                    VALUES (:tenant, :targetType, :attrNo, :attrName, :valueSetNo, :displayOrder)
                    """)
                    .param("targetType", definition.targetType())
                    .param("attrNo", definition.attrNo())
                    .param("attrName", definition.attrName())
                    .param("displayOrder", definition.displayOrder())
                    .param("valueSetNo", definition.valueSetNo())
                    .update();
            return Result.DONE;
        } catch (DuplicateKeyException e) {
            return Result.DUPLICATE;
        }
    }

    /**
     * 属性の定義の名前・表示順・選択肢の属性番号を変える（対象の種類と属性番号は変えられない）。
     *
     * <p>データがある属性の選択肢の属性番号は変えない（データの値の意味が変わるため）。
     * 選択肢の属性番号を変えるときは、同じ対象の別の属性と重ならないようにする。
     *
     * @param tenant ログインしている人のテナント
     * @param definition 変えたあとの定義（対象の種類と属性番号で行を決める）
     * @return {@link Result#DONE}、定義がなければ {@link Result#NOT_FOUND}、データがある属性の選択肢の属性番号を変えようとしたら
     *         {@link Result#IN_USE}、選択肢の属性番号を別の属性が使っていれば {@link Result#VALUES_TAKEN}
     */
    @Transactional
    Result updateDefinition(TenantContext tenant, DefinitionRow definition) {
        Optional<DefinitionRow> current = findDefinition(tenant, definition.targetType(), definition.attrNo());
        if (current.isEmpty()) {
            return Result.NOT_FOUND;
        }
        if (current.get().valueSetNo() != definition.valueSetNo()) {
            if (isDefinitionUsed(tenant, definition.targetType(), definition.attrNo())) {
                return Result.IN_USE;
            }
            if (isValueSetNoTaken(tenant, definition.targetType(), definition.attrNo(), definition.valueSetNo())) {
                return Result.VALUES_TAKEN;
            }
        }
        try {
            db.sql(tenant, """
                    UPDATE t_attribute_definitions
                       SET attr_name = :attrName, value_set_no = :valueSetNo, display_order = :displayOrder
                     WHERE tenant_code = :tenant AND target_type = :targetType AND attr_no = :attrNo
                    """)
                    .param("targetType", definition.targetType())
                    .param("attrNo", definition.attrNo())
                    .param("attrName", definition.attrName())
                    .param("displayOrder", definition.displayOrder())
                    .param("valueSetNo", definition.valueSetNo())
                    .update();
            return Result.DONE;
        } catch (DuplicateKeyException e) {
            // 確認したあとに、別の操作で同じ選択肢の属性番号が使われた
            return Result.VALUES_TAKEN;
        }
    }

    /**
     * 属性の定義を削除する。データがある属性は削除しない。
     *
     * @param tenant ログインしている人のテナント
     * @param targetType 対象の種類
     * @param attrNo     属性番号
     * @return {@link Result#DONE}、データがあれば {@link Result#IN_USE}、定義がなければ {@link Result#NOT_FOUND}
     */
    @Transactional
    Result removeDefinition(TenantContext tenant, String targetType, int attrNo) {
        if (isDefinitionUsed(tenant, targetType, attrNo)) {
            return Result.IN_USE;
        }
        int removed = db.sql(tenant, """
                DELETE FROM t_attribute_definitions
                 WHERE tenant_code = :tenant AND target_type = :targetType AND attr_no = :attrNo
                """)
                .param("targetType", targetType)
                .param("attrNo", attrNo)
                .update();
        return removed == 1 ? Result.DONE : Result.NOT_FOUND;
    }

    // ---- 属性の選択肢

    /**
     * 選択肢をすべて読む。講義・学生のデータと属性の木で使っている数も数える。
     *
     * @param tenant ログインしている人のテナント
     * @return 選択肢（選択肢の属性番号・表示順の順）
     */
    List<ValueRow> findValues(TenantContext tenant) {
        Map<String, Integer> usage = valueUsage(tenant);
        return db.sql(tenant, """
                SELECT value_code, value_set_no, value_name, display_order, 0 AS used
                  FROM t_attribute_values
                 WHERE tenant_code = :tenant
                 ORDER BY value_set_no, display_order, value_code
                """)
                .query(ValueRow.class)
                .list()
                .stream()
                .map(v -> new ValueRow(v.valueCode(), v.valueSetNo(), v.valueName(), v.displayOrder(),
                        usage.getOrDefault(v.valueCode(), 0)))
                .toList();
    }

    // 選択肢コード → 講義・学生のデータと属性の木で使っている数
    private Map<String, Integer> valueUsage(TenantContext tenant) {
        String union = Arrays.stream(AttributeTarget.values()).map(AttributeTarget::attributeTable)
                .flatMap(table -> ATTR_NAMES.stream()
                        .map(column -> " SELECT " + column + " AS value_code FROM " + table
                                + " WHERE tenant_code = :tenant"))
                .collect(Collectors.joining(" UNION ALL"));
        Map<String, Integer> usage = new HashMap<>();
        db.sql(tenant, "SELECT value_code, COUNT(*) AS used FROM (" + union
                + " UNION ALL SELECT value_code FROM t_attribute_nodes WHERE tenant_code = :tenant) x"
                + " WHERE value_code IS NOT NULL GROUP BY value_code")
                .query((rs, rowNum) -> usage.put(rs.getString("value_code"), rs.getInt("used")))
                .list();
        return usage;
    }

    /**
     * 選択肢を講義・学生のデータか属性の木で使っているかを判定する（削除の前の確認）。
     *
     * <p>使っているかどうかだけ分かればよいので、表・列ごとに 1 件見つかったところで止める（件数を出す画面は {@code valueUsage}）。
     * コードの比べ方は DB の照合順序（大文字・小文字などを区別しない）。
     */
    private boolean isValueUsed(TenantContext tenant, String valueCode) {
        List<String> sqls = new ArrayList<>();
        for (AttributeTarget target : AttributeTarget.values()) {
            for (String column : ATTR_NAMES) {
                sqls.add("SELECT 1 FROM " + target.attributeTable()
                        + " WHERE tenant_code = :tenant AND " + column + " = :valueCode LIMIT 1");
            }
        }
        sqls.add("SELECT 1 FROM t_attribute_nodes WHERE tenant_code = :tenant AND value_code = :valueCode LIMIT 1");
        return sqls.stream().anyMatch(sql -> db.sql(tenant, sql)
                .param("valueCode", valueCode)
                .query(Integer.class)
                .optional()
                .isPresent());
    }

    /**
     * 選択肢を追加する。
     *
     * @param tenant ログインしている人のテナント
     * @param value  追加する選択肢（{@code used} は使わない）
     * @return {@link Result#DONE}、同じコードがすでにあれば {@link Result#DUPLICATE}
     */
    Result insertValue(TenantContext tenant, ValueRow value) {
        try {
            db.sql(tenant, """
                    INSERT INTO t_attribute_values (tenant_code, value_code, value_set_no, value_name, display_order)
                    VALUES (:tenant, :valueCode, :valueSetNo, :valueName, :displayOrder)
                    """)
                    .param("valueCode", value.valueCode())
                    .param("valueSetNo", value.valueSetNo())
                    .param("valueName", value.valueName())
                    .param("displayOrder", value.displayOrder())
                    .update();
            return Result.DONE;
        } catch (DuplicateKeyException e) {
            return Result.DUPLICATE;
        }
    }

    /**
     * 選択肢の名前と表示順を変える（コードと属性番号は変えられない）。
     *
     * @param tenant ログインしている人のテナント
     * @param value  変えたあとの選択肢（コードで行を決める。属性番号と {@code used} は使わない）
     * @return {@link Result#DONE}、選択肢がなければ {@link Result#NOT_FOUND}
     */
    Result updateValue(TenantContext tenant, ValueRow value) {
        int updated = db.sql(tenant, """
                UPDATE t_attribute_values
                   SET value_name = :valueName, display_order = :displayOrder
                 WHERE tenant_code = :tenant AND value_code = :valueCode
                """)
                .param("valueCode", value.valueCode())
                .param("valueName", value.valueName())
                .param("displayOrder", value.displayOrder())
                .update();
        return updated == 1 ? Result.DONE : Result.NOT_FOUND;
    }

    /**
     * 選択肢を削除する。講義・学生のデータか属性の木で使っていれば削除しない。
     *
     * @param tenant ログインしている人のテナント
     * @param valueCode 選択肢コード
     * @return {@link Result#DONE}、使っていれば {@link Result#IN_USE}、選択肢がなければ {@link Result#NOT_FOUND}
     */
    @Transactional
    Result removeValue(TenantContext tenant, String valueCode) {
        if (isValueUsed(tenant, valueCode)) {
            return Result.IN_USE;
        }
        try {
            int removed = db.sql(tenant, """
                    DELETE FROM t_attribute_values
                     WHERE tenant_code = :tenant AND value_code = :valueCode
                    """)
                    .param("valueCode", valueCode)
                    .update();
            return removed == 1 ? Result.DONE : Result.NOT_FOUND;
        } catch (DataIntegrityViolationException e) {
            // 確認したあとに、別の操作で使われた
            return Result.IN_USE;
        }
    }

    // ---- 属性の木

    /**
     * 属性の木のノードをすべて読む。子の数と、経路を使っている講義・学生の属性の行の数も数える。
     *
     * @param tenant ログインしている人のテナント
     * @return ノード（木の上から順。親の次にその子を、兄弟は表示順の順に並べる）
     */
    List<NodeRow> findNodes(TenantContext tenant) {
        List<NodeRow> all = db.sql(tenant, """
                SELECT n.node_code, n.parent_node_code, n.value_code, v.value_name, v.value_set_no, n.display_order,
                       0 AS depth,
                       (SELECT COUNT(*) FROM t_attribute_nodes c
                         WHERE c.tenant_code = n.tenant_code AND c.parent_node_code = n.node_code) AS children,
                       0 AS used
                  FROM t_attribute_nodes n
                  JOIN t_attribute_values v ON v.tenant_code = n.tenant_code AND v.value_code = n.value_code
                 WHERE n.tenant_code = :tenant
                 ORDER BY n.display_order, n.node_code
                """)
                .query(NodeRow.class)
                .list();
        Map<String, List<NodeRow>> byParent = new HashMap<>();
        for (NodeRow node : all) {
            byParent.computeIfAbsent(node.parentNodeCode() == null ? "" : node.parentNodeCode(),
                    k -> new ArrayList<>()).add(node);
        }
        // 経路（小文字）→ その経路の講義・学生の属性の行の数（コードは大文字・小文字を区別しない）
        Map<String, Integer> used = new HashMap<>();
        pathCounts(tenant).forEach(p -> used.merge(p.path().toLowerCase(Locale.ROOT), p.rows(), Integer::sum));
        List<NodeRow> ordered = new ArrayList<>(all.size());
        addSubtree(byParent, "", 0, used, ordered);
        return ordered;
    }

    private static void addSubtree(Map<String, List<NodeRow>> byParent, String parent, int depth,
            Map<String, Integer> used, List<NodeRow> ordered) {
        for (NodeRow node : byParent.getOrDefault(parent, List.of())) {
            ordered.add(new NodeRow(node.nodeCode(), node.parentNodeCode(), node.valueCode(), node.valueName(),
                    node.valueSetNo(), node.displayOrder(), depth, node.children(),
                    used.getOrDefault(node.nodeCode().toLowerCase(Locale.ROOT), 0)));
            addSubtree(byParent, node.nodeCode(), depth + 1, used, ordered);
        }
    }

    /**
     * 講義・学生（対象ごと）の、木の経路ごとの属性の行の数を数える。
     *
     * @param tenant ログインしている人のテナント
     * @return 経路ごとの行の数。木の属性に値のない行は入れない。木がなければ空
     */
    List<PathCount> pathCounts(TenantContext tenant) {
        List<PathCount> counts = new ArrayList<>();
        for (AttributeTarget target : AttributeTarget.values()) {
            String path = pathExpression(tenant, target);
            if (path == null) {
                continue;
            }
            AttributeCatalog catalog = attributes.findCatalog(tenant, target);
            db.sql(tenant, "SELECT " + path + " AS path_code, COUNT(*) AS row_count"
                    + " FROM " + target.attributeTable() + " t"
                    + " WHERE t.tenant_code = :tenant AND " + path + " <> ''"
                    + " GROUP BY path_code ORDER BY path_code")
                    .query((rs, rowNum) -> counts.add(new PathCount(target, rs.getString("path_code"),
                            names(catalog, rs.getString("path_code")), rs.getInt("row_count"))))
                    .list();
        }
        return counts;
    }

    /**
     * 講義・学生の属性の組み合わせのうち、属性の木にない経路を探す（木の画面の「属性の木にない組み合わせ」、SQL で直接入れたデータなど）。
     *
     * @param tenant ログインしている人のテナント
     * @return 木にない経路ごとの行の数（対象・経路の順）。なければ空
     */
    List<PathCount> pathsOutsideTree(TenantContext tenant) {
        Set<String> nodes = db.sql(tenant, """
                SELECT node_code
                  FROM t_attribute_nodes
                 WHERE tenant_code = :tenant
                """)
                .query(String.class)
                .list()
                .stream()
                .map(code -> code.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        return pathCounts(tenant).stream()
                .filter(p -> !nodes.contains(p.path().toLowerCase(Locale.ROOT)))
                .toList();
    }

    // 経路の名前（例：「蒲田 → 情報処理科」）
    private static String names(AttributeCatalog catalog, String path) {
        return Arrays.stream(path.split("-")).map(catalog::valueName).collect(Collectors.joining(" → "));
    }

    /**
     * 対象の属性の表（別名 t）で、木の経路を作る SQL の式（CONCAT_WS('-', t.attr_03, t.attr_04, …)、値のない列は飛ばされる）。
     * 列は、このテナントの木に使う属性番号から、木の上から順に作る（属性番号の数や順はテナントごとに違うので、コードに書かない）。木がなければ null
     */
    private String pathExpression(TenantContext tenant, AttributeTarget target) {
        List<Integer> treeAttrNos = attributes.findTreeAttrNos(tenant, target);
        if (treeAttrNos.isEmpty()) {
            return null;
        }
        return "CONCAT_WS('-', " + treeAttrNos.stream()
                .map(attrNo -> "t." + ATTR_NAMES.get(attrNo - 1))
                .collect(Collectors.joining(", ")) + ")";
    }

    /**
     * 属性の木にノードを追加する。
     *
     * <p>ノードコードは、親のノードコードと選択肢コードを "-" でつないだもの（最上位は選択肢コード）。
     * DB の確認制約 {@code chk_attribute_nodes_path} でも、この形を確かめる。
     *
     * @param tenant ログインしている人のテナント
     * @param parentNodeCode 親のノードコード（最上位に足すときは {@code null}）
     * @param valueCode      選択肢コード
     * @param displayOrder   表示順
     * @return {@link Result#DONE}、親か選択肢がなければ {@link Result#NOT_FOUND}、同じ親の下に同じ選択肢があれば {@link Result#DUPLICATE}
     */
    Result insertNode(TenantContext tenant, String parentNodeCode, String valueCode, int displayOrder) {
        String nodeCode = parentNodeCode == null ? valueCode : parentNodeCode + "-" + valueCode;
        try {
            int inserted = db.sql(tenant, """
                    INSERT INTO t_attribute_nodes (tenant_code, node_code, parent_node_code, value_code, display_order)
                    SELECT v.tenant_code, :nodeCode, :parentNodeCode, v.value_code, :displayOrder
                      FROM t_attribute_values v
                     WHERE v.tenant_code = :tenant AND v.value_code = :valueCode
                       AND (:parentNodeCode IS NULL OR EXISTS (SELECT 1 FROM t_attribute_nodes p
                                                                WHERE p.tenant_code = v.tenant_code
                                                                  AND p.node_code = :parentNodeCode))
                    """)
                    .param("nodeCode", nodeCode)
                    .param("parentNodeCode", parentNodeCode, Types.VARCHAR)
                    .param("valueCode", valueCode)
                    .param("displayOrder", displayOrder)
                    .update();
            return inserted == 1 ? Result.DONE : Result.NOT_FOUND;
        } catch (DuplicateKeyException e) {
            return Result.DUPLICATE;
        }
    }

    /**
     * ノードの表示順を変える（ノードコード・親・選択肢は変えられない）。
     *
     * @param tenant ログインしている人のテナント
     * @param nodeCode     ノードコード
     * @param displayOrder 表示順
     * @return {@link Result#DONE}、ノードがなければ {@link Result#NOT_FOUND}
     */
    Result updateNode(TenantContext tenant, String nodeCode, int displayOrder) {
        int updated = db.sql(tenant, """
                UPDATE t_attribute_nodes SET display_order = :displayOrder
                 WHERE tenant_code = :tenant AND node_code = :nodeCode
                """)
                .param("nodeCode", nodeCode)
                .param("displayOrder", displayOrder)
                .update();
        return updated == 1 ? Result.DONE : Result.NOT_FOUND;
    }

    /**
     * 属性の木のノードを削除する。
     *
     * <p>子があれば削除しない（先に子を削除する）。講義・学生のデータがこのノードの経路を使っていても削除しない
     * （削除すると、そのデータの組み合わせが木にないことになり、画面の絞り込みや入力の選択肢に出なくなるため。先にデータを直す）。
     *
     * @param tenant ログインしている人のテナント
     * @param nodeCode ノードコード
     * @return 削除の結果
     */
    @Transactional
    NodeRemoveResult removeNode(TenantContext tenant, String nodeCode) {
        // 子・使っているデータがあるかどうかだけ分かればよいので、1 件見つかったところで止める
        boolean hasChildren = db.sql(tenant, """
                SELECT 1
                  FROM t_attribute_nodes
                 WHERE tenant_code = :tenant AND parent_node_code = :nodeCode
                 LIMIT 1
                """)
                .param("nodeCode", nodeCode)
                .query(Integer.class)
                .optional()
                .isPresent();
        if (hasChildren) {
            return NodeRemoveResult.HAS_CHILDREN;
        }
        for (AttributeTarget target : AttributeTarget.values()) {
            String path = pathExpression(tenant, target);
            if (path != null && db.sql(tenant, "SELECT 1 FROM " + target.attributeTable() + " t"
                    + " WHERE t.tenant_code = :tenant AND " + path + " = :nodeCode LIMIT 1")
                    .param("nodeCode", nodeCode)
                    .query(Integer.class)
                    .optional()
                    .isPresent()) {
                return NodeRemoveResult.USED;
            }
        }
        int removed = db.sql(tenant, """
                DELETE FROM t_attribute_nodes
                 WHERE tenant_code = :tenant AND node_code = :nodeCode
                """)
                .param("nodeCode", nodeCode)
                .update();
        return removed == 1 ? NodeRemoveResult.REMOVED : NodeRemoveResult.NOT_FOUND;
    }

    // 対象の種類 → 属性の値を持つ表。SQL に表名を埋め込むので、AttributeTarget にあるものだけ許す
    private static String table(String targetType) {
        return AttributeTarget.fromCode(targetType)
                .orElseThrow(() -> new IllegalArgumentException("対象の種類が不正です: " + targetType))
                .attributeTable();
    }
}
