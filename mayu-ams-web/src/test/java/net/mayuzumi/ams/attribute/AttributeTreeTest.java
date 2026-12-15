package net.mayuzumi.ams.attribute;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class AttributeTreeTest {

    @Test
    void neecTreeIsSchoolCollegeDepartment() {
        // 学科の上は、カレッジ（蒲田・八王子）と学校（カレッジのない北海道）
        Map<Integer, Set<Integer>> parents = Map.of(
                5, Set.of(3, 4),
                4, Set.of(3),
                3, Set.of());

        assertThat(AttributeRepository.treeOrder(parents)).containsExactly(3, 4, 5);
    }

    @Test
    void noNodesMeansNoTree() {
        assertThat(AttributeRepository.treeOrder(Map.of())).isEmpty();
    }

    @Test
    void loopIsLeftOut() {
        Map<Integer, Set<Integer>> parents = Map.of(
                3, Set.of(),
                4, Set.of(3, 5),
                5, Set.of(4));

        assertThat(AttributeRepository.treeOrder(parents)).containsExactly(3);
    }
}
