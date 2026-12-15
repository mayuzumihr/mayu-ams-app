package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.util.UriComponentsBuilder;

/** 一覧のページ分け（1 ページの行数・ページ・ページ送りと行数の切り替えの URL） */
class PagingTest {

    /** 一覧を、そのクエリー文字列（ブラウザーが送ったまま）で開いたことにする */
    private static Paging paging(String query, int total) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/lectures");
        request.setQueryString(query);
        if (query != null) {
            UriComponentsBuilder.fromPath("/lectures").query(query).build().getQueryParams()
                    .forEach((name, values) -> request.addParameter(name, values.toArray(String[]::new)));
        }
        return Paging.of(request, "/lectures", total);
    }

    /** 行数ごとの、切り替えた一覧の URL */
    private static Map<Integer, String> sizeUrls(Paging paging) {
        return paging.sizes().stream().collect(Collectors.toMap(Paging.SizeChoice::size, Paging.SizeChoice::url));
    }

    @Test
    void sizeIsOneOfTheChoices() {
        assertThat(Paging.SIZES).containsExactly(50, 100, 300, 1000);
        assertThat(Paging.size(null)).isEqualTo(50);
        assertThat(Paging.size("100")).isEqualTo(100);
        assertThat(Paging.size(" 300 ")).isEqualTo(300);
        assertThat(Paging.size("1000")).isEqualTo(1000);
        // 選べない値は 50（大きな値で、たくさんの行を読ませない）
        for (String value : new String[] {"", "7", "0", "-50", "500", "99999999999", "abc", "50.0"}) {
            assertThat(Paging.size(value)).as(value).isEqualTo(50);
        }
    }

    @Test
    void defaultIs50Rows() {
        Paging paging = paging(null, 120);
        assertThat(paging.size()).isEqualTo(50);
        assertThat(paging.pages()).isEqualTo(3);
        assertThat(paging.page()).isEqualTo(1);
        assertThat(paging.offset()).isZero();
        assertThat(paging.prevUrl()).isNull();
        assertThat(paging.nextUrl()).isEqualTo("/lectures?page=2");
        assertThat(paging.sizes()).extracting(Paging.SizeChoice::selected).containsExactly(true, false, false, false);
    }

    @Test
    void chosenSizeDecidesPagesAndOffset() {
        Paging paging = paging("q=L&size=100&page=2", 250);
        assertThat(paging.size()).isEqualTo(100);
        assertThat(paging.pages()).isEqualTo(3);
        assertThat(paging.page()).isEqualTo(2);
        assertThat(paging.offset()).isEqualTo(100);
        // ページ送りは条件と行数を残す
        assertThat(paging.prevUrl()).isEqualTo("/lectures?q=L&size=100&page=1");
        assertThat(paging.nextUrl()).isEqualTo("/lectures?q=L&size=100&page=3");
        assertThat(paging.sizes()).extracting(Paging.SizeChoice::selected).containsExactly(false, true, false, false);

        // ちょうど割り切れるとき・0 件のとき
        assertThat(paging("size=300", 600).pages()).isEqualTo(2);
        assertThat(paging("size=300", 601).pages()).isEqualTo(3);
        Paging empty = paging("size=1000", 0);
        assertThat(empty.pages()).isEqualTo(1);
        assertThat(empty.page()).isEqualTo(1);
        assertThat(empty.prevUrl()).isNull();
        assertThat(empty.nextUrl()).isNull();
    }

    @Test
    void pageOutOfRangeIsClamped() {
        assertThat(paging("size=100&page=9", 250).page()).isEqualTo(3);
        assertThat(paging("size=100&page=0", 250).page()).isEqualTo(1);
        assertThat(paging("size=100&page=abc", 250).page()).isEqualTo(1);
        assertThat(paging("size=100&page=99999999999", 250).page()).isEqualTo(1);
        // 選べない行数は 50 行で数える
        Paging invalid = paging("size=7&page=3", 250);
        assertThat(invalid.size()).isEqualTo(50);
        assertThat(invalid.page()).isEqualTo(3);
        assertThat(invalid.offset()).isEqualTo(100);
    }

    @Test
    void sizeUrlKeepsConditionsAndFirstRow() {
        // 50 行の 3 ページ目（101〜150 行目）。行数を変えると、101 行目が入るページへ
        Map<Integer, String> urls = sizeUrls(paging("q=%E6%95%B0&attr_03=K&page=3", 400));
        assertThat(urls).containsEntry(50, "/lectures?q=%E6%95%B0&attr_03=K&page=3")
                .containsEntry(100, "/lectures?q=%E6%95%B0&attr_03=K&size=100&page=2")
                .containsEntry(300, "/lectures?q=%E6%95%B0&attr_03=K&size=300")
                .containsEntry(1000, "/lectures?q=%E6%95%B0&attr_03=K&size=1000");

        // 100 行の 2 ページ目（101〜200 行目）から 50 行へ。50 行（初期値）は URL に付けない
        urls = sizeUrls(paging("size=100&page=2", 400));
        assertThat(urls).containsEntry(50, "/lectures?page=3")
                .containsEntry(100, "/lectures?size=100&page=2")
                .containsEntry(300, "/lectures?size=300")
                .containsEntry(1000, "/lectures?size=1000");

        // 1 ページ目からは、どの行数でも 1 ページ目（page を付けない）
        urls = sizeUrls(paging(null, 400));
        assertThat(urls).containsEntry(50, "/lectures").containsEntry(100, "/lectures?size=100");
    }

    @Test
    void sizeParamIsOnlyForChosenSize() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/lectures");
        assertThat(Paging.sizeParam(request)).isNull();
        request.setParameter("size", "50");
        assertThat(Paging.sizeParam(request)).isNull();
        request.setParameter("size", "7");
        assertThat(Paging.sizeParam(request)).isNull();
        request.setParameter("size", "300");
        assertThat(Paging.sizeParam(request)).isEqualTo("300");
    }
}
