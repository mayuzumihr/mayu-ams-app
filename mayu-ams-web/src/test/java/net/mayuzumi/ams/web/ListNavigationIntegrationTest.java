package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import jakarta.servlet.http.Cookie;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/** 一覧のページ送り（表の上と下）と、詳細の画面から同じ条件の一覧へ戻ること */
class ListNavigationIntegrationTest extends IntegrationTestBase {

    /**
     * ログインのセッションの cookie。セッションは Spring Session（DB に持つ）なので、
     * ブラウザーと同じく、返ってきた SESSION の cookie を次のリクエストに付ける
     */
    private Cookie sessionCookie;

    /** ログインするユーザー（ふつうは事務職員。ユーザーの管理は管理者だけなので、そのテストでは変える） */
    private String loginUser = "stf";

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        if (sessionCookie != null) {
            request = request.cookie(sessionCookie);
        }
        ResultActions result = mvc.perform(request.with(TestLogin.as("NEEC", loginUser)));
        Cookie cookie = result.andReturn().getResponse().getCookie("SESSION");
        if (cookie != null) {
            sessionCookie = cookie;
        }
        return result;
    }

    /** 同じセッション（同じログイン）で GET する */
    private ResultActions get(String url) throws Exception {
        return perform(MockMvcRequestBuilders.get(url));
    }

    private ResultActions post(String url, String... params) throws Exception {
        var request = MockMvcRequestBuilders.post(url).with(csrf());
        for (int i = 0; i < params.length; i += 2) {
            request = request.param(params[i], params[i + 1]);
        }
        return perform(request);
    }

    private static int occurrences(String text, String part) {
        return text.split(Pattern.quote(part), -1).length - 1;
    }

    @Test
    void lectureDetailReturnsToListWithSameFilter() throws Exception {
        // 条件を覚える前は、条件なしの一覧へ戻る
        get("/lectures/L000000001").andExpect(content().string(containsString("href=\"/lectures\">← 講義一覧")));

        get("/lectures?q=&attr_03=K&attr_04=D1").andExpect(status().isOk());
        get("/lectures/L000000001")
                .andExpect(content().string(containsString("href=\"/lectures?q=&amp;attr_03=K&amp;attr_04=D1\">← 講義一覧")));

        // 講義の操作（POST して詳細の画面に戻る）のあとも、同じ条件を覚えている
        post("/lectures/L000000001/periods", "lectureDate", "2026-10-05", "periodNo", "1")
                .andExpect(redirectedUrl("/lectures/L000000001?pm=2026-10"));
        get("/lectures/L000000001")
                .andExpect(content().string(containsString("href=\"/lectures?q=&amp;attr_03=K&amp;attr_04=D1\">← 講義一覧")));

        // 条件をクリアした一覧を出すと、条件なしに戻る
        get("/lectures");
        get("/lectures/L000000001").andExpect(content().string(containsString("href=\"/lectures\">← 講義一覧")));

        // 別のログイン（セッション）には、条件は伝わらない
        get("/lectures?attr_03=H");
        mvc.perform(MockMvcRequestBuilders.get("/lectures/L000000001")
                .with(TestLogin.as("NEEC", "stf")))
                .andExpect(content().string(containsString("href=\"/lectures\">← 講義一覧")));
    }

    @Test
    void studentDetailAndDeleteReturnToListWithSameKeyword() throws Exception {
        get("/students?q=S0000&page=1").andExpect(status().isOk());
        get("/students/S00000001")
                .andExpect(content().string(containsString("href=\"/students?q=S0000&amp;page=1\">← 学生一覧")));
        get("/students/new")
                .andExpect(content().string(containsString("href=\"/students?q=S0000&amp;page=1\">← 学生一覧")));

        // 削除したあとも、同じ条件の一覧へ
        post("/students/S00000003/delete").andExpect(redirectedUrl("/students?q=S0000&page=1"));
        assertThat(count("SELECT COUNT(*) FROM t_students WHERE student_code = 'S00000003'")).isZero();
    }

    @Test
    void userDetailAndDeleteReturnToListWithSameFilter() throws Exception {
        loginUser = "adm";
        // 条件を覚える前は、条件なしの一覧へ戻る
        get("/users/tch").andExpect(content().string(containsString("href=\"/users\">← ユーザー一覧")));

        get("/users?q=t&role=TEACHER").andExpect(status().isOk());
        get("/users/tch")
                .andExpect(content().string(containsString("href=\"/users?q=t&amp;role=TEACHER\">← ユーザー一覧")));
        get("/users/new")
                .andExpect(content().string(containsString("href=\"/users?q=t&amp;role=TEACHER\">← ユーザー一覧")));

        // 削除したあとも、同じ条件の一覧へ（講義担当でない tch2 を削除する）
        post("/users/tch2/delete").andExpect(redirectedUrl("/users?q=t&role=TEACHER"));
        assertThat(count("SELECT COUNT(*) FROM t_users WHERE user_id = 'tch2'")).isZero();
    }

    @Test
    void pagerIsShownAboveAndBelowTheTable() throws Exception {
        // 1 ページ（50 件）に収まるときも、「← 前へ」「次へ →」を押せないボタンで出す
        String only = get("/lectures").andReturn().getResponse().getContentAsString();
        assertThat(occurrences(only, "<span class=\"disabled\" aria-disabled=\"true\">← 前へ</span>")).isEqualTo(2);
        assertThat(occurrences(only, "<span class=\"disabled\" aria-disabled=\"true\">次へ →</span>")).isEqualTo(2);
        assertThat(only).doesNotContain("rel=\"prev\"", "rel=\"next\"");

        jdbc.sql("""
                INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name)
                WITH RECURSIVE seq (seq) AS (SELECT 1 UNION ALL SELECT seq + 1 FROM seq WHERE seq < 60)
                SELECT 'NEEC', CONCAT('P', LPAD(seq, 9, '0')), CONCAT('ページ送り', seq) FROM seq
                """).update();

        String first = get("/lectures").andReturn().getResponse().getContentAsString();
        assertThat(occurrences(first, "rel=\"next\">次へ →</a>")).isEqualTo(2);
        assertThat(occurrences(first, "<span class=\"disabled\" aria-disabled=\"true\">← 前へ</span>")).isEqualTo(2);
        assertThat(first).doesNotContain("rel=\"prev\"");
        // 上のページ送りは、表より前にある
        assertThat(first.indexOf("次へ →")).isLessThan(first.indexOf("<table>"));

        String second = get("/lectures?page=2").andReturn().getResponse().getContentAsString();
        assertThat(occurrences(second, "rel=\"prev\">← 前へ</a>")).isEqualTo(2);
        assertThat(occurrences(second, "<span class=\"disabled\" aria-disabled=\"true\">次へ →</span>")).isEqualTo(2);
        assertThat(second).doesNotContain("rel=\"next\"");
    }

    @Test
    void pageSizeDecidesRowsAndIsKept() throws Exception {
        jdbc.sql("""
                INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name)
                WITH RECURSIVE seq (seq) AS (SELECT 1 UNION ALL SELECT seq + 1 FROM seq WHERE seq < 160)
                SELECT 'NEEC', CONCAT('P', LPAD(seq, 9, '0')), CONCAT('ページ送り', seq) FROM seq
                """).update();
        int total = count("SELECT COUNT(*) FROM t_lectures WHERE tenant_code = 'NEEC'");

        // 初期値は 50 行。表の右上に行数のプルダウン（選択肢の値は、その行数に切り替えた URL）
        String first = get("/lectures").andReturn().getResponse().getContentAsString();
        assertThat(occurrences(first, "<td><a href=\"/lectures/")).isEqualTo(50);
        assertThat(first).contains("<select data-page-size autocomplete=\"off\">",
                "<option value=\"/lectures\" selected=\"selected\">50 行</option>",
                "<option value=\"/lectures?size=100\">100 行</option>",
                "<option value=\"/lectures?size=300\">300 行</option>",
                "<option value=\"/lectures?size=1000\">1000 行</option>",
                "src=\"/js/page-size.js\"");
        assertThat(first.indexOf("data-page-size")).isLessThan(first.indexOf("<table>"));
        // 初期値なら、絞り込みのフォームに行数を付けない
        assertThat(first).doesNotContain("name=\"size\"");

        // 100 行：ページの数・行の数・ページ送りの URL が行数に合う
        String hundred = get("/lectures?size=100").andReturn().getResponse().getContentAsString();
        int pages = (total + 99) / 100;
        assertThat(hundred).contains(total + " 件（1 / " + pages + " ページ）");
        assertThat(occurrences(hundred, "<td><a href=\"/lectures/")).isEqualTo(100);
        assertThat(occurrences(hundred, "href=\"/lectures?size=100&amp;page=2\" rel=\"next\"")).isEqualTo(2);
        assertThat(hundred).contains("<option value=\"/lectures?size=100\" selected=\"selected\">100 行</option>",
                "<option value=\"/lectures\">50 行</option>");
        // 絞り込み・条件をクリアでも行数を残し、データのダウンロードには付けない
        assertThat(hundred).contains("<input type=\"hidden\" name=\"size\" value=\"100\">",
                "href=\"/lectures?clear=1&amp;size=100\">条件をクリア</a>",
                "href=\"/lectures/upload/data\">講義データのダウンロード</a>");

        // 2 ページ目（101 行目から）。50 行にすると 101 行目が入る 3 ページ目、300 行なら 1 ページ目
        String secondPage = get("/lectures?q=P&size=100&page=2").andReturn().getResponse().getContentAsString();
        assertThat(secondPage).contains("<option value=\"/lectures?q=P&amp;page=3\">50 行</option>",
                "<option value=\"/lectures?q=P&amp;size=300\">300 行</option>",
                "href=\"/lectures/upload/data?q=P\">講義データのダウンロード</a>",
                "href=\"/lectures?q=P&amp;size=100&amp;page=1\" rel=\"prev\"");
        // 詳細の画面の「← 講義一覧」も、同じ行数・同じページに戻る
        get("/lectures/P000000001")
                .andExpect(content().string(containsString("href=\"/lectures?q=P&amp;size=100&amp;page=2\">← 講義一覧")));

        // 選べない行数は 50 行
        String invalid = get("/lectures?size=500").andReturn().getResponse().getContentAsString();
        assertThat(occurrences(invalid, "<td><a href=\"/lectures/")).isEqualTo(50);
        assertThat(invalid).doesNotContain("name=\"size\"").contains("selected=\"selected\">50 行</option>");
    }

    @Test
    void pageSizeIsShownOnStudentsUsersAndRateLists() throws Exception {
        // 学生・出席率リストは事務職員、ユーザーは管理者
        assertThat(get("/students?size=300").andReturn().getResponse().getContentAsString())
                .contains("selected=\"selected\">300 行</option>",
                        "<input type=\"hidden\" name=\"size\" value=\"300\">",
                        "href=\"/students?clear=1&amp;size=300\">条件をクリア</a>",
                        "href=\"/students/upload/data\">学生データのダウンロード</a>",
                        "src=\"/js/page-size.js\"");

        String rate = get("/lists/students-summary?run=1&size=1000&page=1").andReturn().getResponse().getContentAsString();
        assertThat(rate).contains("<option value=\"/lists/students-summary?run=1&amp;size=1000\" selected=\"selected\">1000 行</option>",
                "<option value=\"/lists/students-summary?run=1\">50 行</option>",
                "<input type=\"hidden\" name=\"size\" value=\"1000\">",
                "href=\"/lists/students-summary?clear=1&amp;size=1000\">条件をクリア</a>",
                "href=\"/lists/students-summary/csv\" data-csv-download>CSV でダウンロード（全件）</a>",
                "src=\"/js/page-size.js\"");
        // プルダウンは結果（前後のページを先に読んだときに入れ替える部分）の中
        assertThat(rate.indexOf("data-page-size")).isGreaterThan(rate.indexOf("id=\"rate-result\""));
        // 結果を出す前は、プルダウンはないが、「作成」で行数を残す
        String form = get("/lists/students-summary?size=1000").andReturn().getResponse().getContentAsString();
        assertThat(form).doesNotContain("data-page-size", "page-size.js")
                .contains("<input type=\"hidden\" name=\"size\" value=\"1000\">");

        loginUser = "adm";
        sessionCookie = null;
        assertThat(get("/users?role=TEACHER&size=100").andReturn().getResponse().getContentAsString())
                .contains("<option value=\"/users?role=TEACHER&amp;size=100\" selected=\"selected\">100 行</option>",
                        "<input type=\"hidden\" name=\"size\" value=\"100\">",
                        "href=\"/users?size=100\">条件をクリア</a>",
                        "href=\"/users/upload/data?role=TEACHER\">ユーザーデータのダウンロード</a>",
                        "src=\"/js/page-size.js\"");
    }
}
