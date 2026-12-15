package net.mayuzumi.ams.attribute;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class AttributeCatalogTest {

    private final AttributeDefinition school = new AttributeDefinition(3, "学校", 3);
    private final AttributeDefinition college = new AttributeDefinition(4, "カレッジ", 4);
    private final AttributeDefinition term = new AttributeDefinition(2, "期", 2);

    private final AttributeCatalog catalog = new AttributeCatalog(
            List.of(term, school, college),
            List.of(new AttributeValue("T1", 2, "前期"),
                    new AttributeValue("K", 3, "蒲田"),
                    new AttributeValue("CL04", 4, "ＩＴカレッジ"),
                    new AttributeValue("CL99", 4, "どこにもないカレッジ")),
            List.of(3, 4),
            Map.of("K", List.of(""), "CL04", List.of("G", "K")));

    @Test
    void currentValueOutsideTreeIsKeptWhenUnchanged() {
        // 今の値（学校 蒲田・カレッジ どこにもないカレッジ）は木にない組み合わせ（木からノードが消えたときなど）
        List<String> attrs = new ArrayList<>(Collections.nCopies(10, (String) null));
        attrs.set(2, "K");
        attrs.set(3, "CL99");
        assertThat(catalog.outsideTree(attrs)).isEqualTo("蒲田 → どこにもないカレッジ");
        assertThat(AttributeCatalog.valuesOf(attrs)).containsExactly(Map.entry(3, "K"), Map.entry(4, "CL99"));
        // 変更欄の選択肢には、今の値を残す（名前に印を付ける）。木にある値だけなら、今までどおり
        assertThat(catalog.options(college, "CL99")).extracting(AttributeValue::valueName)
                .containsExactly("ＩＴカレッジ", "どこにもないカレッジ（属性の木にない値）");
        assertThat(catalog.options(college, "cl04")).extracting(AttributeValue::valueCode).containsExactly("CL04");
        assertThat(catalog.options(college, null)).extracting(AttributeValue::valueCode).containsExactly("CL04");
        // 木の属性を変えていなければ、木の組み合わせは確かめない（ほかの属性は変えられる）。変えたら確かめる
        Map<Integer, String> current = AttributeCatalog.valuesOf(attrs);
        assertThat(catalog.validate(Map.of(3, "K", 4, "CL99"))).isPresent();
        assertThat(catalog.validate(Map.of(3, "K", 4, "CL99"), current)).isEmpty();
        assertThat(catalog.validate(Map.of(2, "T1", 3, "k", 4, "cl99"), current)).isEmpty();
        assertThat(catalog.validate(Map.of(3, "K", 4, "CL04"), current)).isEmpty();
        assertThat(catalog.validate(Map.of(4, "CL99"), current)).hasValue("属性の組み合わせが、属性の木にありません：どこにもないカレッジ");
        // 変えた属性の値は、今までどおり選択肢にあるかを確かめる
        assertThat(catalog.validate(Map.of(2, "K", 3, "K", 4, "CL99"), current)).hasValue("期 の選択肢にない値です：K");
        // 木にある組み合わせなら、注意は出さない
        attrs.set(3, "CL04");
        assertThat(catalog.outsideTree(attrs)).isNull();
    }

    @Test
    void conditionValuesAndRequiredAttributes() {
        // 条件の欄：定義のある属性だけを、登録されている形に直して欄の名前ごとに取り出す（選択肢にない値はそのまま）
        assertThat(catalog.columnValuesFrom(Map.of("attr_03", " k ", "attr_04", "XX", "attr_09", "Z", "q", "a")))
                .containsExactly(Map.entry("attr_03", "K"), Map.entry("attr_04", "XX"));
        // 必ず選ぶ属性：attr_no が 1〜値で定義のあるもの（1 は定義がないので飛ばす）
        assertThat(catalog.definitionsUpTo(3)).extracting(AttributeDefinition::column).containsExactly("attr_02", "attr_03");
        assertThat(catalog.definitionsUpTo(0)).isEmpty();
        assertThat(catalog.requiredError(3, Map.of("attr_03", "K"))).hasValue("期を選んでください。");
        assertThat(catalog.requiredError(4, Map.of())).hasValue("期・学校・カレッジを選んでください。");
        assertThat(catalog.requiredError(3, Map.of("attr_02", "T1", "attr_03", "K"))).isEmpty();
    }

    @Test
    void treeOptionsAreOnlyValuesInTheTree() {
        assertThat(catalog.options(college)).extracting(AttributeValue::valueCode).containsExactly("CL04");
        assertThat(catalog.options(term)).extracting(AttributeValue::valueCode).containsExactly("T1");
    }

    @Test
    void parentsAndLevels() {
        assertThat(catalog.parentsOf("CL04")).isEqualTo("G K");
        assertThat(catalog.parentsOf("K")).isEmpty();
        assertThat(catalog.treeLevel(school)).isZero();
        assertThat(catalog.treeLevel(college)).isEqualTo(1);
        assertThat(catalog.treeLevel(term)).isNull();
    }

    @Test
    void canonicalValueIgnoresCaseButNotTheAttribute() {
        assertThat(catalog.canonicalValue(school, "k")).hasValue("K");
        assertThat(catalog.canonicalValue(college, "cl04")).hasValue("CL04");
        // ほかの属性の選択肢のコードは、DB の外部キーは通るが、この属性の選択肢ではない
        assertThat(catalog.canonicalValue(school, "CL04")).isEmpty();
        assertThat(catalog.canonicalValue(term, "K")).isEmpty();
    }

    @Test
    void screenInputIsStoredInRegisteredForm() {
        // 画面の入力（attr_NN）は、大文字・小文字が違っても登録されている形に直す。選択肢にないものはそのまま（validate でエラー）
        assertThat(catalog.hasValue(school, "k")).isTrue();
        assertThat(catalog.hasValue(school, "CL04")).isFalse();
        assertThat(catalog.valuesFrom(Map.of("attr_03", " k ", "attr_04", "cl04", "attr_02", "")))
                .containsExactly(Map.entry(3, "K"), Map.entry(4, "CL04"));
        assertThat(catalog.valuesFrom(Map.of("attr_03", "zz"))).containsExactly(Map.entry(3, "zz"));
        // validate に小文字のまま渡しても、木の経路は登録されている形で比べる
        assertThat(catalog.validate(Map.of(3, "k", 4, "cl04"))).isEmpty();
    }

    @Test
    void validateChecksValueSetAndTree() {
        assertThat(catalog.validate(Map.of(3, "K", 4, "CL04"))).isEmpty();
        assertThat(catalog.validate(Map.of(2, "T1"))).isEmpty();
        assertThat(catalog.validate(Map.of(3, "CL04"))).hasValue("学校 の選択肢にない値です：CL04");
        assertThat(catalog.validate(Map.of(7, "K"))).hasValue("属性 7 は定義されていません。");
        // 木の上の段がないカレッジだけ、木にない値
        assertThat(catalog.validate(Map.of(4, "CL04"))).hasValue("属性の組み合わせが、属性の木にありません：ＩＴカレッジ");
        assertThat(catalog.validate(Map.of(3, "K", 4, "CL99")))
                .hasValue("属性の組み合わせが、属性の木にありません：蒲田 → どこにもないカレッジ");
    }

    @Test
    void samplesUseTreePaths() {
        // 木のいちばん下の段（カレッジ）の経路 G-CL04・K-CL04 を順に使う。G は選択肢にないので入れない。期は最初の選択肢
        assertThat(catalog.samples(3, "2026")).containsExactly(
                Map.of(2, "T1", 4, "CL04"),
                Map.of(2, "T1", 3, "K", 4, "CL04"),
                Map.of(2, "T1", 4, "CL04"));
        // 木に入らない属性は、コードに preferred を含む選択肢を先に選ぶ
        AttributeCatalog years = new AttributeCatalog(List.of(new AttributeDefinition(1, "年度", 1)),
                List.of(new AttributeValue("FY2025", 1, "2025年度"), new AttributeValue("FY2026", 1, "2026年度")),
                List.of(), Map.of());
        assertThat(years.samples(1, "2026")).containsExactly(Map.of(1, "FY2026"));
        assertThat(years.samples(1, "2030")).containsExactly(Map.of(1, "FY2025"));
    }
}
