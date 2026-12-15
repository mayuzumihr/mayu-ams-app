package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;

class ListReturnTest {

    private final MockHttpSession session = new MockHttpSession();

    /** 一覧を、そのクエリー文字列（ブラウザーが送ったまま）で表示したことにする */
    private void showList(String query) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/lectures");
        request.setSession(session);
        request.setQueryString(query);
        ListReturn.remember(request, "/lectures");
    }

    private String backUrl() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/lectures/L1");
        request.setSession(session);
        return ListReturn.url(request, "/lectures");
    }

    @Test
    void returnsToListWithSameQuery() {
        assertThat(backUrl()).isEqualTo("/lectures");
        showList("q=%E6%95%B0&attr_03=K&page=2");
        assertThat(backUrl()).isEqualTo("/lectures?q=%E6%95%B0&attr_03=K&page=2");
        // 条件なしの一覧を出したら、条件を忘れる
        showList(null);
        assertThat(backUrl()).isEqualTo("/lectures");
    }

    @Test
    void malformedOrTooLongQueryIsNotUsed() {
        // % のあとが 16 進数でない
        showList("q=%ZZ");
        assertThat(backUrl()).isEqualTo("/lectures");
        // URL に使えない文字がそのまま入っている
        showList("q=<script>");
        assertThat(backUrl()).isEqualTo("/lectures");
        // 長すぎる
        showList("q=" + "a".repeat(2001));
        assertThat(backUrl()).isEqualTo("/lectures");
    }

    @Test
    void withoutSessionReturnsToPlainList() {
        assertThat(ListReturn.url(new MockHttpServletRequest(), "/lectures")).isEqualTo("/lectures");
    }
}
