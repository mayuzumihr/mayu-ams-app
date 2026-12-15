package net.mayuzumi.ams.attribute;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.mayuzumi.ams.web.CsvUpload;

/**
 * CSV ファイルの属性の列（講義・学生のアップロードで同じ）。
 *
 * <p>列は、テナントの属性の定義（{@code t_attribute_definitions}）の表示順に 1 つずつ。見出しは「属性：学校」の形
 * （「年度」のように、属性でない列と同じ名前の属性があるため）。値は選択肢のコード（名前は変わることがあるため）で、
 * 大文字・小文字の違いは許して、登録されている形に直す（{@link AttributeCatalog#canonicalValue}）。
 */
public final class AttributeCsv {

    private static final String PREFIX = "属性：";

    private AttributeCsv() {
    }

    /**
     * 属性の列の定義を作る。
     *
     * @param catalog テナントの属性（講義か学生のもの）
     * @return 属性の列（表示順。どれも入れなくてもよい）
     */
    public static List<CsvUpload.Column> columns(AttributeCatalog catalog) {
        return catalog.definitions().stream()
                .map(d -> new CsvUpload.Column(PREFIX + d.attrName(), false, "選択肢のコード（下の一覧）。空なら属性なし"))
                .toList();
    }

    /**
     * アップロードの画面に出す、属性ごとの選択肢のコードの一覧を作る。
     *
     * @param catalog テナントの属性
     * @return 属性ごとの選択肢（コードと名前）
     */
    public static List<CsvUpload.Choices> choices(AttributeCatalog catalog) {
        return catalog.definitions().stream()
                .map(d -> new CsvUpload.Choices(PREFIX + d.attrName(), catalog.options(d).stream()
                        .map(v -> new CsvUpload.Choice(v.valueCode(), v.valueName()))
                        .toList()))
                .toList();
    }

    /**
     * 行の属性の列を読み、属性番号から選択肢コードへの対応にする。
     *
     * <p>コードは全角を半角にし、大文字・小文字の違いは登録されている形に直す。選択肢にないコードと、
     * {@code value_set_no}・属性の木の組み合わせ（{@link AttributeCatalog#validate(Map)}）が正しくないものは、エラーに足す。
     *
     * @param catalog テナントの属性
     * @param row     CSV の行
     * @param first   最初の属性の列の位置（0 から。属性の列は表示順に続けて並ぶ）
     * @param errors  エラーを足すリスト（「3 行目：…」の形）
     * @return 属性番号 → 選択肢コード（登録されている形）。空の列は入れない
     */
    public static Map<Integer, String> read(AttributeCatalog catalog, CsvUpload.Row row, int first,
            List<String> errors) {
        Map<Integer, String> values = new LinkedHashMap<>();
        boolean valid = true;
        List<AttributeDefinition> definitions = catalog.definitions();
        for (int i = 0; i < definitions.size(); i++) {
            AttributeDefinition definition = definitions.get(i);
            String code = CsvUpload.code(row.get(first + i));
            if (code.isEmpty()) {
                continue;
            }
            Optional<String> canonical = catalog.canonicalValue(definition, code);
            if (canonical.isEmpty()) {
                errors.add(CsvUpload.lineError(row.lineNo(),
                        PREFIX + definition.attrName() + "「" + code + "」は、この属性の選択肢にありません。"));
                valid = false;
            } else {
                values.put(definition.attrNo(), canonical.get());
            }
        }
        if (valid) {
            catalog.validate(values).ifPresent(e -> errors.add(CsvUpload.lineError(row.lineNo(), e)));
        }
        return values;
    }

    /**
     * テンプレートファイルの見本の 1 行の、属性の列の値を作る。
     *
     * @param catalog テナントの属性
     * @param values  属性番号 → 選択肢コード（{@link AttributeCatalog#samples(int, String)} など）
     * @return 属性の列の値（表示順。値のない属性は空文字）
     */
    public static List<String> sample(AttributeCatalog catalog, Map<Integer, String> values) {
        return catalog.definitions().stream()
                .map(d -> values.getOrDefault(d.attrNo(), ""))
                .toList();
    }

    /**
     * 確認の画面に出す、属性の列の値を作る。
     *
     * @param catalog テナントの属性
     * @param values  属性番号 → 選択肢コード
     * @return 属性の列の値（表示順。選択肢の名前。値のない属性は空文字）
     */
    public static List<String> preview(AttributeCatalog catalog, Map<Integer, String> values) {
        List<String> names = new ArrayList<>();
        for (AttributeDefinition definition : catalog.definitions()) {
            String code = values.get(definition.attrNo());
            names.add(code == null ? "" : catalog.valueName(code));
        }
        return names;
    }
}
