package net.mayuzumi.ams.attribute;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * ある対象（学生・講義、{@link AttributeTarget}）の、テナントの属性の定義と選択肢と属性の木。
 *
 * <p>画面の欄・一覧の絞り込み・CSV の列を作り、入力された値を確かめる。{@link AttributeRepository#findCatalog} で、リクエストのたびに作る
 * （テナントのデータはキャッシュしない）。属性の数や意味はコードに書かず、ここから作る。
 *
 * <p>属性の木（{@code t_attribute_nodes}）に入る属性は、木にある値だけを選択肢にし、値ごとの親ノードを画面に渡して、
 * 上の段で選んだものに合う選択肢だけを出せるようにする（{@code attribute-tree.js}）。
 * 木の経路は、木の属性の値を、木の上から順（属性番号の順ではない）に、値のないものを飛ばして "-" でつないだもの。
 *
 * <p>選択肢コードは、画面の入力も CSV も大文字・小文字を区別せずに探し、登録されている形に直してから保存する
 * （{@link #canonicalValue(AttributeDefinition, String)}）。
 */
public final class AttributeCatalog {

    private final List<AttributeDefinition> definitions;
    private final Map<Integer, List<AttributeValue>> valuesBySetNo;
    private final Map<String, String> namesByCode;
    private final List<Integer> treeAttrNos;
    private final Map<String, List<String>> parentsByValue;

    /**
     * オブジェクトの生成（{@link AttributeRepository} が呼び出す）。
     *
     * @param definitions    属性の定義（表示順）
     * @param values         テナントの選択肢（すべての属性番号のもの）
     * @param treeAttrNos    木に使う属性番号（上から順）。木がなければ空
     * @param parentsByValue 選択肢コード → その値のノードの親ノードコード（同じ値が木の複数の場所にあれば複数。最上位は空文字）
     */
    AttributeCatalog(List<AttributeDefinition> definitions, List<AttributeValue> values,
            List<Integer> treeAttrNos, Map<String, List<String>> parentsByValue) {
        this.definitions = List.copyOf(definitions);
        this.valuesBySetNo = values.stream().collect(Collectors.groupingBy(AttributeValue::valueSetNo));
        this.namesByCode = values.stream()
                .collect(Collectors.toMap(AttributeValue::valueCode, AttributeValue::valueName, (a, b) -> a));
        this.treeAttrNos = List.copyOf(treeAttrNos);
        this.parentsByValue = Map.copyOf(parentsByValue);
    }

    /**
     * 属性の定義を返す。
     *
     * @return 表示順に並べた属性の定義
     */
    public List<AttributeDefinition> definitions() {
        return definitions;
    }

    /**
     * 属性番号の定義を返す。
     *
     * @param attrNo 属性番号（1〜10）
     * @return 定義。定義がなければ {@code null}
     */
    public AttributeDefinition definition(int attrNo) {
        return definitions.stream().filter(d -> d.attrNo() == attrNo).findFirst().orElse(null);
    }

    /**
     * 選択肢コードが、その属性の選択肢（{@code t_attribute_values}）にあるかを判定する。木にあるかは見ない。
     *
     * @param definition 属性の定義
     * @param valueCode  選択肢コード（大文字・小文字は区別しない。DB の照合順序と同じ）
     * @return その属性の選択肢（{@code value_set_no} が同じもの）にあれば {@code true}
     */
    public boolean hasValue(AttributeDefinition definition, String valueCode) {
        return canonicalValue(definition, valueCode).isPresent();
    }

    /**
     * 選択肢コードを、登録されている形に直す。
     *
     * <p>大文字・小文字を区別せずに探す（例：fy2026 → FY2026）。画面の入力は {@link #valuesFrom(Map)}、
     * CSV の取り込みは {@link AttributeCsv#read} で、この形に直してから使う（小文字のまま DB に入れない）。
     *
     * @param definition 属性の定義
     * @param valueCode  選択肢コード
     * @return {@code t_attribute_values} に登録されている形のコード。その属性の選択肢になければ空
     */
    public Optional<String> canonicalValue(AttributeDefinition definition, String valueCode) {
        return valuesBySetNo.getOrDefault(definition.valueSetNo(), List.of()).stream()
                .map(AttributeValue::valueCode)
                .filter(code -> code.equalsIgnoreCase(valueCode))
                .findFirst();
    }

    /**
     * 属性の値を確かめる（登録・CSV・新しい年度の属性で使う）。
     *
     * <p>定義のある属性か、その属性の選択肢（{@code value_set_no} が同じもの）か、木の属性の組み合わせが木の経路にあるかを見る。
     * 外部キーは選択肢がテナントにあるかしか見ないので、ほかの属性のコードもここで止める。
     *
     * @param values 属性番号 → 選択肢コード（選ばなかった属性は入れない）
     * @return 問題がなければ空、あれば画面に出す理由
     */
    public Optional<String> validate(Map<Integer, String> values) {
        return validate(values, Map.of());
    }

    /**
     * 属性の値を確かめる。ただし、今の値から変えていない属性は確かめない（詳細の画面での変更）。
     *
     * <p>木の属性を 1 つも変えていなければ、木の組み合わせも確かめない。属性の木からノードが消えたなどで、今の組み合わせが
     * 木にない講義・学生でも、属性を変えずに講義名などを変えられるようにするため（変えた属性は、今までどおり確かめる）。
     *
     * @param values  属性番号 → 選択肢コード（変えたあとの値。選ばなかった属性は入れない）
     * @param current 属性番号 → 選択肢コード（今の値。新しく登録するときは空）
     * @return 問題がなければ空、あれば画面に出す理由
     */
    public Optional<String> validate(Map<Integer, String> values, Map<Integer, String> current) {
        for (Map.Entry<Integer, String> entry : values.entrySet()) {
            AttributeDefinition definition = definition(entry.getKey());
            if (definition == null) {
                return Optional.of("属性 " + entry.getKey() + " は定義されていません。");
            }
            if (!sameValue(entry.getValue(), current.get(entry.getKey())) && !hasValue(definition, entry.getValue())) {
                return Optional.of(definition.attrName() + " の選択肢にない値です：" + entry.getValue());
            }
        }
        if (treeAttrNos.stream().allMatch(attrNo -> sameValue(values.get(attrNo), current.get(attrNo)))) {
            return Optional.empty();
        }
        // 木の属性で選んだ値を上から順に "-" でつなぐと、ノードコード（経路）になるはず。
        // 値は登録されている形に直してから木と比べる
        List<String> path = treePath(values);
        if (!path.isEmpty() && !hasNode(path)) {
            return Optional.of("属性の組み合わせが、属性の木にありません："
                    + path.stream().map(this::valueName).collect(Collectors.joining(" → ")));
        }
        return Optional.empty();
    }

    /**
     * 今の値の木の属性の組み合わせが、属性の木にないかを調べる（講義・学生の詳細の画面の注意に使う）。
     *
     * @param attrs {@code attr_01}〜{@code attr_10} の選択肢コード（使わない属性は {@code null}）
     * @return 木にないとき、その組み合わせの名前（例：「北海道 → 情報処理科」）。木にあるか、木の属性に値がなければ {@code null}
     */
    public String outsideTree(List<String> attrs) {
        Map<Integer, String> values = valuesOf(attrs);
        List<String> path = treePath(values);
        if (path.isEmpty() || hasNode(path)) {
            return null;
        }
        return path.stream().map(this::valueName).collect(Collectors.joining(" → "));
    }

    /**
     * 列の並びの値を、属性番号からの対応にする。
     *
     * @param attrs {@code attr_01}〜{@code attr_10} の選択肢コード（使わない属性は {@code null}）
     * @return 属性番号 → 選択肢コード（{@code null} は入れない。列の順）
     */
    public static Map<Integer, String> valuesOf(List<String> attrs) {
        Map<Integer, String> values = new LinkedHashMap<>();
        for (int i = 0; i < attrs.size(); i++) {
            if (attrs.get(i) != null) {
                values.put(i + 1, attrs.get(i));
            }
        }
        return values;
    }

    // 木の属性の値を、木の上から順に並べたもの（値のない属性は飛ばす）。選択肢にあるコードは登録されている形に直す
    private List<String> treePath(Map<Integer, String> values) {
        return treeAttrNos.stream()
                .filter(attrNo -> values.get(attrNo) != null)
                .map(attrNo -> {
                    AttributeDefinition definition = definition(attrNo);
                    String code = values.get(attrNo);
                    return definition == null ? code : canonicalValue(definition, code).orElse(code);
                })
                .toList();
    }

    // 同じ値か（どちらも空、または大文字・小文字を区別せずに同じ）
    private static boolean sameValue(String a, String b) {
        return a == null || b == null ? a == b : a.equalsIgnoreCase(b);
    }

    // 経路（上から順の選択肢コード）のノードが木にあるか。ノードコードは「親のノードコード-選択肢コード」（chk_attribute_nodes_path）
    private boolean hasNode(List<String> path) {
        String parent = String.join("-", path.subList(0, path.size() - 1));
        return parentsByValue.getOrDefault(path.getLast(), List.of()).stream()
                .anyMatch(p -> p.equalsIgnoreCase(parent));
    }

    /**
     * CSV のテンプレートファイルの見本の行に入れる、属性の値を作る。
     *
     * <p>木の属性は、木のいちばん下の段にある経路を上から順に使う（行ごとに別の経路）。
     * 木に入らない属性は、コードに {@code preferred} を含む選択肢があればそれを、なければ最初の選択肢にする
     * （例：年度の列が 2026 なら、属性の年度も FY2026 にそろえる）。選択肢がない属性は入れない。
     *
     * @param count     行の数
     * @param preferred 木に入らない属性で選びたい選択肢のコードに含まれる文字（今の年度の数字など）
     * @return 行ごとの、属性番号 → 選択肢コード
     */
    public List<Map<Integer, String>> samples(int count, String preferred) {
        List<List<String>> paths = new ArrayList<>();
        AttributeDefinition deepest = treeAttrNos.isEmpty() ? null : definition(treeAttrNos.getLast());
        if (deepest != null) {
            for (AttributeValue value : options(deepest)) {
                for (String parent : parentsByValue.getOrDefault(value.valueCode(), List.of())) {
                    List<String> path = new ArrayList<>(
                            parent.isEmpty() ? List.of() : Arrays.asList(parent.split("-")));
                    path.add(value.valueCode());
                    paths.add(path);
                }
            }
        }
        List<Map<Integer, String>> samples = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Map<Integer, String> values = new LinkedHashMap<>();
            for (AttributeDefinition definition : definitions) {
                if (treeLevel(definition) == null) {
                    List<AttributeValue> options = options(definition);
                    options.stream().filter(v -> v.valueCode().contains(preferred)).findFirst()
                            .or(() -> options.stream().findFirst())
                            .ifPresent(v -> values.put(definition.attrNo(), v.valueCode()));
                }
            }
            if (!paths.isEmpty()) {
                for (String code : paths.get(i % paths.size())) {
                    treeAttrNos.stream()
                            .map(this::definition)
                            .filter(d -> d != null && hasValue(d, code))
                            .findFirst()
                            .ifPresent(d -> values.put(d.attrNo(), code));
                }
            }
            samples.add(values);
        }
        return samples;
    }

    /**
     * 画面の入力から、定義のある属性の値だけを取り出す。
     *
     * <p>選択肢にあるコードは、大文字・小文字が違っても登録されている形に直す（例：k → K。小文字のまま DB に入れない）。
     * 選択肢にないコードはそのまま返し、{@link #validate(Map)} でエラーにする。
     *
     * @param params 画面の入力（欄の名前 {@code attr_01} など → 選択肢コード）。ほかの欄があってもよい
     * @return 属性番号 → 選択肢コード（空の入力は入れない。表示順）
     */
    public Map<Integer, String> valuesFrom(Map<String, String> params) {
        Map<Integer, String> values = new LinkedHashMap<>();
        for (AttributeDefinition definition : definitions) {
            String value = params.get(definition.column());
            if (value != null && !value.isBlank()) {
                String code = value.strip();
                values.put(definition.attrNo(), canonicalValue(definition, code).orElse(code));
            }
        }
        return values;
    }

    /**
     * 条件の欄（出席率リスト・出席の一括ダウンロード）から、定義のある属性の値だけを、欄の名前ごとに取り出す。
     *
     * <p>{@link #valuesFrom(Map)} と同じく、選択肢にあるコードは登録されている形に直し、選択肢にないコードはそのまま返す
     * （そのまま SQL のパラメーターにするので、どの行にも合わない）。
     *
     * @param params 画面の入力（欄の名前 {@code attr_01} など → 選択肢コード）。ほかの欄があってもよい
     * @return 欄の名前 → 選択肢コード（空の入力は入れない。表示順）
     */
    public Map<String, String> columnValuesFrom(Map<String, String> params) {
        Map<String, String> values = new LinkedHashMap<>();
        valuesFrom(params).forEach((attrNo, code) -> values.put(definition(attrNo).column(), code));
        return values;
    }

    /**
     * 必ず選ぶ属性（{@code attr_no} が 1〜{@code upTo} で、定義のあるもの）を返す（役割の属性レベル）。
     *
     * @param upTo 属性レベル（0 なら必ず選ぶ属性はない）
     * @return 必ず選ぶ属性（表示順。{@code display_order} は判定には使わない）
     */
    public List<AttributeDefinition> definitionsUpTo(int upTo) {
        return definitions.stream().filter(d -> d.attrNo() <= upTo).toList();
    }

    /**
     * 必ず選ぶ属性のうち、選ばれていないものがあれば、画面に出す文を返す。
     *
     * @param upTo     属性レベル
     * @param selected 選んだ属性（欄の名前 → 選択肢コード。{@link #columnValuesFrom}）
     * @return 例：「年度・学校を選んでください。」。すべて選んであれば空
     */
    public Optional<String> requiredError(int upTo, Map<String, String> selected) {
        List<String> missing = definitionsUpTo(upTo).stream()
                .filter(d -> !selected.containsKey(d.column()))
                .map(AttributeDefinition::attrName)
                .toList();
        return missing.isEmpty() ? Optional.empty() : Optional.of(String.join("・", missing) + "を選んでください。");
    }

    /**
     * 覚えておいた条件（cookie）から、今も選択肢にある属性の値だけを取り出す。
     *
     * <p>{@link #valuesFrom(Map)} と違い、選択肢にないコード（消された選択肢・書き換えられた値）は入れない（その欄は空にする）。
     * 選択肢にあるコードは、登録されている形に直す。
     *
     * @param values 欄の名前（{@code attr_01} など）→ 選択肢コード。ほかの名前があってもよい
     * @return 欄の名前 → 選択肢コード（定義のある属性だけ。表示順）
     */
    public Map<String, String> knownColumnValues(Map<String, String> values) {
        Map<String, String> known = new LinkedHashMap<>();
        for (AttributeDefinition definition : definitions) {
            String value = values.get(definition.column());
            if (value != null && !value.isBlank()) {
                canonicalValue(definition, value.strip()).ifPresent(code -> known.put(definition.column(), code));
            }
        }
        return known;
    }

    /**
     * 詳細の画面の変更欄の選択肢を返す。
     *
     * <p>{@link #options(AttributeDefinition)} と同じだが、今の値が選択肢にないとき（木から消えた値など）は、
     * 最後に足して、名前に「（属性の木にない値）」を付ける。今の値を画面で黙って「（なし）」にしないため。
     *
     * @param definition 属性の定義
     * @param current    今の値（なければ {@code null}）
     * @return 選択肢
     */
    public List<AttributeValue> options(AttributeDefinition definition, String current) {
        List<AttributeValue> options = options(definition);
        if (current == null || options.stream().anyMatch(v -> v.valueCode().equalsIgnoreCase(current))) {
            return options;
        }
        List<AttributeValue> withCurrent = new ArrayList<>(options);
        withCurrent.add(new AttributeValue(current, definition.valueSetNo(), valueName(current) + "（属性の木にない値）"));
        return withCurrent;
    }

    /**
     * 木に使う属性番号を返す。
     *
     * @return 属性番号（木の上から順）。木がなければ空
     */
    public List<Integer> treeAttrNos() {
        return treeAttrNos;
    }

    /**
     * 属性の選択肢を返す。
     *
     * @param definition 属性の定義
     * @return 選択肢（表示順）。木の属性は、木にある値だけ
     */
    public List<AttributeValue> options(AttributeDefinition definition) {
        List<AttributeValue> values = valuesBySetNo.getOrDefault(definition.valueSetNo(), List.of());
        if (treeLevel(definition) == null) {
            return values;
        }
        return values.stream().filter(v -> parentsByValue.containsKey(v.valueCode())).toList();
    }

    /**
     * 属性の、木の段を返す。
     *
     * @param definition 属性の定義
     * @return 木の段（0 が最上位）。木に入らない属性は {@code null}
     */
    public Integer treeLevel(AttributeDefinition definition) {
        int level = treeAttrNos.indexOf(definition.attrNo());
        return level >= 0 ? level : null;
    }

    /**
     * 選択肢の値の、木の親ノードを返す（画面の選択肢の {@code data-} 属性に入れ、上の段に合うものだけを出す）。
     *
     * @param valueCode 選択肢コード（登録されている形）
     * @return 親ノードコードを空白で区切ったもの（最上位の値は空文字）。木にない値は {@code null}
     */
    public String parentsOf(String valueCode) {
        List<String> parents = parentsByValue.get(valueCode);
        return parents == null ? null : String.join(" ", parents).strip();
    }

    /**
     * 選択肢コードの名前を返す（画面に出す名前は、必ずここから出す）。
     *
     * @param valueCode 選択肢コード（登録されている形）
     * @return 選択肢の名前。{@code null} なら空文字、選択肢になければコードをそのまま返す
     */
    public String valueName(String valueCode) {
        return valueCode == null ? "" : namesByCode.getOrDefault(valueCode, valueCode);
    }
}
