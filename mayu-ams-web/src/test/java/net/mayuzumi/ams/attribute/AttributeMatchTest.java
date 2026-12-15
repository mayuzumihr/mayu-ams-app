package net.mayuzumi.ams.attribute;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.mayuzumi.ams.attribute.AttributeMatch.Column;

/** 履修者の追加と、属性の合わない履修の注意で比べる属性の組（選択肢の属性番号 value_set_no が同じもの） */
class AttributeMatchTest {

    @Test
    void pairsAttributesWithSameValueSetNo() {
        // 講義：1 年度・2 期・3 学校・5 学科。学生：1 年度・2 学校・4 学科・5 学年。属性番号と選択肢の属性番号は別
        List<AttributeDefinition> lecture = List.of(
                new AttributeDefinition(1, "年度", 1), new AttributeDefinition(2, "期", 2),
                new AttributeDefinition(3, "学校", 3), new AttributeDefinition(5, "学科", 5));
        List<AttributeDefinition> student = List.of(
                new AttributeDefinition(1, "年度", 1), new AttributeDefinition(2, "学校", 3),
                new AttributeDefinition(4, "学科", 5), new AttributeDefinition(5, "学年", 6));
        assertThat(AttributeMatch.columns(lecture, student)).containsExactly(
                new Column("attr_01", "attr_01"),
                new Column("attr_03", "attr_02"),
                new Column("attr_05", "attr_04"));
    }

    @Test
    void noPairsWhenNothingInCommon() {
        assertThat(AttributeMatch.columns(
                List.of(new AttributeDefinition(1, "期", 2)), List.of(new AttributeDefinition(1, "学年", 6))))
                .isEmpty();
        assertThat(AttributeMatch.columns(List.of(), List.of())).isEmpty();
    }
}
